package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Category;
import com.auction.system.domain.Product;
import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.repository.ProductEmbeddingRepository.EmbeddingStateProjection;
import com.auction.system.repository.ProductRepository;
import com.auction.system.service.AiRecommendClient.EmbedItem;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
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
    private CategoryRepository categoryRepository;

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
            categoryRepository,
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

    // ------------------------------------------------------------------ tiền tố danh mục trong văn bản E5

    private static final long CAT_CERAMIC = 2L;
    private static final long CAT_COIN = 7L;

    private void categories() {
        when(categoryRepository.findAll()).thenReturn(List.of(category(CAT_CERAMIC, "Gốm sứ"), category(CAT_COIN, "Tiền xu & Tem")));
    }

    private void echoEmbed() {
        when(client.embed(anyList())).thenAnswer(inv -> {
            Map<Long, float[]> out = new LinkedHashMap<>();
            for (EmbedItem item : (List<EmbedItem>) inv.getArgument(0)) {
                out.put(item.id(), new float[] { 1f });
            }
            return out;
        });
    }

    private List<EmbedItem> sentItems() {
        ArgumentCaptor<List<EmbedItem>> sent = ArgumentCaptor.forClass(List.class);
        verify(client).embed(sent.capture());
        return sent.getValue();
    }

    @Test
    void nameSentToE5HasCategoryPrefix() {
        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(
            List.of(product(1L, CAT_CERAMIC, "Lọ sứ men lam cổ", "", "Thời Nguyễn"))
        );
        when(embeddingRepository.findAllStates()).thenReturn(List.of());
        echoEmbed();

        service.sync();

        assertThat(sentItems()).containsExactly(new EmbedItem(1L, "Gốm sứ: Lọ sứ men lam cổ", "", "Thời Nguyễn"));
        ArgumentCaptor<List<ProductEmbedding>> saved = ArgumentCaptor.forClass(List.class);
        verify(embeddingRepository).saveAll(saved.capture());
        assertThat(saved.getValue().get(0).getSourceHash()).isEqualTo(
            ProductEmbeddingSyncService.sourceHash("Gốm sứ: Lọ sứ men lam cổ", "", "Thời Nguyễn")
        );
    }

    @Test
    void oldHashWithoutPrefixIsReEmbedded() {
        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(
            List.of(product(1L, CAT_CERAMIC, "Lọ sứ men lam cổ", "", "Thời Nguyễn"))
        );
        when(embeddingRepository.findAllStates()).thenReturn(
            List.of(state(1L, MODEL, ProductEmbeddingSyncService.sourceHash("Lọ sứ men lam cổ", "", "Thời Nguyễn")))
        );
        echoEmbed();

        assertThat(service.sync().candidates()).isEqualTo(1);
        assertThat(sentItems()).extracting(EmbedItem::name).containsExactly("Gốm sứ: Lọ sứ men lam cổ");
    }

    @Test
    void newHashSameModelIsNotSentAgain() {
        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(
            List.of(product(1L, CAT_CERAMIC, "Lọ sứ men lam cổ", "", "Thời Nguyễn"))
        );
        when(embeddingRepository.findAllStates()).thenReturn(
            List.of(state(1L, MODEL, ProductEmbeddingSyncService.sourceHash("Gốm sứ: Lọ sứ men lam cổ", "", "Thời Nguyễn")))
        );

        assertThat(service.sync().candidates()).isZero();
        verify(client, never()).embed(anyList());
    }

    @Test
    void movingProductToAnotherCategoryChangesHash() {
        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        // Vector cũ được tạo khi sản phẩm còn ở danh mục 2; admin chuyển sang danh mục 7.
        when(productRepository.findAll(any(Specification.class))).thenReturn(
            List.of(product(1L, CAT_COIN, "Lọ sứ men lam cổ", "", "Thời Nguyễn"))
        );
        when(embeddingRepository.findAllStates()).thenReturn(
            List.of(state(1L, MODEL, ProductEmbeddingSyncService.sourceHash("Gốm sứ: Lọ sứ men lam cổ", "", "Thời Nguyễn")))
        );
        echoEmbed();

        service.sync();

        assertThat(sentItems()).extracting(EmbedItem::name).containsExactly("Tiền xu & Tem: Lọ sứ men lam cổ");
    }

    @Test
    void unknownCategoryKeepsPlainName() {
        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(product(1L, 999L, "Lọ sứ men lam cổ", "", "")));
        when(embeddingRepository.findAllStates()).thenReturn(List.of());
        echoEmbed();

        service.sync();

        assertThat(sentItems()).extracting(EmbedItem::name).containsExactly("Lọ sứ men lam cổ");
    }

    @Test
    void emptyProductIsStillSkippedEvenWithCategory() {
        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(List.of(product(1L, CAT_CERAMIC, "", "", "")));
        when(embeddingRepository.findAllStates()).thenReturn(List.of());

        assertThat(service.sync().candidates()).isZero();
        verify(client, never()).embed(anyList());
    }

    @Test
    void interestHashFormulaIsUnchangedSoInterestVectorsAreKept() throws Exception {
        // Vector sở thích dùng sourceHash(tên danh mục đã chọn, "", từ khóa): công thức không đổi nên hash đã lưu vẫn khớp.
        String expected = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest("Đồng hồ, Gốm sứ\n\nđồng hồ cơ".getBytes(StandardCharsets.UTF_8))
        );
        assertThat(ProductEmbeddingSyncService.sourceHash("Đồng hồ, Gốm sứ", "", "đồng hồ cơ")).isEqualTo(expected);
        assertThat(
            UserInterestEmbeddingService.buildText(
                9L,
                InterestsCodec.decode(InterestsCodec.encodeDone(List.of(1L, 2L), "đồng hồ cơ", java.time.Instant.now())),
                Map.of(1L, "Đồng hồ", 2L, "Gốm sứ")
            )
                .orElseThrow()
                .hash()
        ).isEqualTo(expected);

        categories();
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        when(productRepository.findAll(any(Specification.class))).thenReturn(List.of());
        when(embeddingRepository.findAllStates()).thenReturn(List.of());
        service.sync();
        verify(interestEmbeddingService).syncAll(MODEL);
    }

    @Test
    void embedNameCases() {
        assertThat(ProductEmbeddingSyncService.embedName("Gốm sứ", "Lọ sứ men lam cổ")).isEqualTo("Gốm sứ: Lọ sứ men lam cổ");
        assertThat(ProductEmbeddingSyncService.embedName(null, " Lọ sứ ")).isEqualTo("Lọ sứ");
        assertThat(ProductEmbeddingSyncService.embedName(" Gốm sứ ", "")).isEqualTo("Gốm sứ");
        assertThat(ProductEmbeddingSyncService.embedName("  ", null)).isEmpty();
    }

    private static Category category(long id, String name) {
        Category c = new Category();
        c.setId(id);
        c.setCategoryName(name);
        return c;
    }

    private static Product product(long id, Long categoryId, String name, String brand, String description) {
        Product p = product(id, name, brand, description);
        p.setCategoryId(categoryId);
        return p;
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
