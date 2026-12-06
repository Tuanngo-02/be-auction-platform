package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Product;
import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.repository.ProductEmbeddingRepository.EmbeddingStateProjection;
import com.auction.system.repository.ProductRepository;
import com.auction.system.service.AiRecommendClient.EmbedItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class ProductEmbeddingSyncServiceTest {

    private static final String MODEL = "intfloat/multilingual-e5-small";

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductEmbeddingRepository embeddingRepository;

    @Mock
    private AiRecommendClient client;

    @Mock
    private ProductVectorCache vectorCache;

    @Mock
    private UserInterestEmbeddingService interestEmbeddingService;

    private final ApplicationProperties properties = new ApplicationProperties();
    private ProductEmbeddingSyncService service;

    @BeforeEach
    void setUp() {
        properties.getAiRecommend().setEnabled(true);
        service = new ProductEmbeddingSyncService(
            productRepository,
            embeddingRepository,
            client,
            vectorCache,
            interestEmbeddingService,
            properties
        );
    }

    @Test
    void sendsOnlyNewChangedOrOtherModelProducts() {
        Product fresh = product(1L, "Rolex Datejust", "Rolex", "Đồng hồ cơ");
        Product unchanged = product(2L, "Longines Master", "Longines", "Đồng hồ Thụy Sĩ");
        Product edited = product(3L, "Nhẫn kim cương", "PNJ", "Mô tả mới");
        Product otherModel = product(4L, "Bình gốm", "", "Men lam");
        Product empty = product(5L, "", "", "");
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(fresh, unchanged, edited, otherModel, empty));
        when(embeddingRepository.findAllStates()).thenReturn(
            List.of(
                state(2L, MODEL, ProductEmbeddingSyncService.sourceHash("Longines Master", "Longines", "Đồng hồ Thụy Sĩ")),
                state(3L, MODEL, ProductEmbeddingSyncService.sourceHash("Nhẫn kim cương", "PNJ", "Mô tả cũ")),
                state(4L, "old-model", ProductEmbeddingSyncService.sourceHash("Bình gốm", "", "Men lam"))
            )
        );
        when(client.embed(anyList())).thenAnswer(inv -> {
            Map<Long, float[]> out = new LinkedHashMap<>();
            for (EmbedItem item : (List<EmbedItem>) inv.getArgument(0)) {
                out.put(item.id(), new float[] { 0.6f, 0.8f });
            }
            return out;
        });

        ProductEmbeddingSyncService.SyncResult result = service.sync();

        ArgumentCaptor<List<EmbedItem>> sent = ArgumentCaptor.forClass(List.class);
        verify(client).embed(sent.capture());
        assertThat(sent.getValue()).extracting(EmbedItem::id).containsExactly(1L, 3L, 4L);
        assertThat(sent.getValue().get(0)).isEqualTo(new EmbedItem(1L, "Rolex Datejust", "Rolex", "Đồng hồ cơ"));

        ArgumentCaptor<List<ProductEmbedding>> saved = ArgumentCaptor.forClass(List.class);
        verify(embeddingRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(ProductEmbedding::getProductId).containsExactly(1L, 3L, 4L);
        assertThat(saved.getValue()).extracting(ProductEmbedding::getModel).containsOnly(MODEL);
        assertThat(saved.getValue().get(1).getSourceHash()).isEqualTo(
            ProductEmbeddingSyncService.sourceHash("Nhẫn kim cương", "PNJ", "Mô tả mới")
        );
        assertThat(saved.getValue().get(0).getUpdatedAt()).isNotNull();
        assertThat(result.candidates()).isEqualTo(3);
        assertThat(result.embedded()).isEqualTo(3);
        verify(vectorCache).reload();
    }

    @Test
    void splitsIntoBatchesOf64() {
        List<Product> many = new ArrayList<>();
        for (long i = 1; i <= 130; i++) {
            many.add(product(i, "Sản phẩm " + i, "", ""));
        }
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(many);
        when(embeddingRepository.findAllStates()).thenReturn(List.of());
        when(client.embed(anyList())).thenAnswer(inv -> {
            Map<Long, float[]> out = new LinkedHashMap<>();
            for (EmbedItem item : (List<EmbedItem>) inv.getArgument(0)) {
                out.put(item.id(), new float[] { 1f });
            }
            return out;
        });

        ProductEmbeddingSyncService.SyncResult result = service.sync();

        ArgumentCaptor<List<EmbedItem>> sent = ArgumentCaptor.forClass(List.class);
        verify(client, times(3)).embed(sent.capture());
        assertThat(sent.getAllValues()).extracting(List::size).containsExactly(64, 64, 2);
        assertThat(result.embedded()).isEqualTo(130);
    }

    @Test
    void skipsWhenServiceNotReady() {
        when(client.currentModel()).thenReturn(Optional.empty());

        assertThat(service.sync().skipped()).isTrue();
        verifyNoInteractions(productRepository, embeddingRepository, vectorCache);
    }

    @Test
    void stopsWithoutSavingWhenEmbedFails() {
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(product(1L, "Rolex", "", "")));
        when(embeddingRepository.findAllStates()).thenReturn(List.of());
        when(client.embed(anyList())).thenReturn(Map.of());

        ProductEmbeddingSyncService.SyncResult result = service.sync();

        assertThat(result.embedded()).isZero();
        verify(embeddingRepository, never()).saveAll(anyList());
        verifyNoInteractions(vectorCache);
    }

    @Test
    void scheduledSyncDoesNothingWhenDisabled() {
        properties.getAiRecommend().setEnabled(false);

        service.scheduledSync();

        verifyNoInteractions(client, productRepository, embeddingRepository);
    }

    @Test
    void sourceHashIsStableSha256Hex() {
        String hash = ProductEmbeddingSyncService.sourceHash("a", "b", "c");
        assertThat(hash)
            .hasSize(64)
            .matches("[0-9a-f]+")
            .isEqualTo(ProductEmbeddingSyncService.sourceHash("a", "b", "c"));
        assertThat(hash).isNotEqualTo(ProductEmbeddingSyncService.sourceHash("a", "b", "d"));
    }

    private static Product product(long id, String name, String brand, String description) {
        Product p = new Product();
        p.setId(id);
        p.setApprovalStatus("APPROVED");
        p.setProductInformation(ProductInfoFormat.compose(name, brand, null, null, description));
        return p;
    }

    private static EmbeddingStateProjection state(long productId, String model, String hash) {
        return new EmbeddingStateProjection() {
            @Override
            public Long getProductId() {
                return productId;
            }

            @Override
            public String getModel() {
                return model;
            }

            @Override
            public String getSourceHash() {
                return hash;
            }
        };
    }
}
