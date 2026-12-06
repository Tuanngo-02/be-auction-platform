package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Auction;
import com.auction.system.domain.Product;
import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.PopularityRepository;
import com.auction.system.repository.PopularityRepository.HotAuctionScore;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.service.ContentConfigService.ContentConfig;
import com.auction.system.service.PopularityConfigService.PopularityConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class SimilarAuctionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final long CAT_WATCH = 1L;
    private static final long CAT_JEWELRY = 2L;
    private static final long CAT_DECOR = 3L;

    // Phiên nguồn: Rolex Datejust. Ứng viên: Rolex Submariner, Longines, nhẫn kim cương, bình gốm.
    private static final long SRC = 10L;
    private static final long SUBMARINER = 11L;
    private static final long LONGINES = 12L;
    private static final long RING = 13L;
    private static final long VASE = 14L;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductEmbeddingRepository embeddingRepository;

    @Mock
    private ContentConfigService contentConfigService;

    @Mock
    private PopularityRepository popularityRepository;

    @Mock
    private PopularityConfigService popularityConfigService;

    @Mock
    private PublicAuctionService publicAuctionService;

    private final ApplicationProperties properties = new ApplicationProperties();
    private final Map<Long, Product> products = new LinkedHashMap<>();
    private final Map<Long, Auction> auctions = new LinkedHashMap<>();
    private SimilarAuctionService service;

    @BeforeEach
    void setUp() {
        properties.getAiRecommend().setEnabled(true);
        service = new SimilarAuctionService(
            auctionRepository,
            productRepository,
            new ProductVectorCache(embeddingRepository),
            contentConfigService,
            popularityRepository,
            popularityConfigService,
            publicAuctionService,
            properties
        );
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));

        // Mã sản phẩm = mã phiên + 100.
        add(SRC, CAT_WATCH, "Đồng hồ Rolex Datejust 36", "Rolex", "Đồng hồ nam cơ tự động");
        add(SUBMARINER, CAT_WATCH, "Đồng hồ Rolex Submariner", " ROLEX ", "Đồng hồ lặn");
        add(LONGINES, CAT_WATCH, "Đồng hồ Longines Master", "Longines", "Đồng hồ cơ Thụy Sĩ");
        add(RING, CAT_JEWELRY, "Nhẫn kim cương", "PNJ", "Nhẫn vàng trắng");
        add(VASE, CAT_DECOR, "Bình gốm Bát Tràng", "", "Bình gốm men lam");

        // λ = 1: không đa dạng hóa, giữ đúng thứ tự theo điểm (các test MMR tự đổi cấu hình).
        lenient()
            .when(contentConfigService.getConfig())
            .thenReturn(new ContentConfig(0.1, 0.1, 10, 1.0, 50));
        lenient()
            .when(auctionRepository.findById(anyLong()))
            .thenAnswer(inv -> Optional.ofNullable(auctions.get((Long) inv.getArgument(0))));
        lenient()
            .when(productRepository.findById(anyLong()))
            .thenAnswer(inv -> Optional.ofNullable(products.get((Long) inv.getArgument(0))));
        lenient()
            .when(productRepository.findAllById(anyIterable()))
            .thenAnswer(inv -> {
                List<Product> found = new ArrayList<>();
                ((Iterable<Long>) inv.getArgument(0)).forEach(id -> {
                    if (products.containsKey(id)) {
                        found.add(products.get(id));
                    }
                });
                return found;
            });
        lenient()
            .when(auctionRepository.findAll(any(Specification.class)))
            .thenAnswer(inv ->
                auctions
                    .values()
                    .stream()
                    .filter(a -> !a.getId().equals(SRC))
                    .toList()
            );
        // Thẻ phiên giả: chỉ chứa auctionId, giữ nguyên thứ tự đầu vào.
        lenient()
            .when(publicAuctionService.buildAuctionCards(anyList()))
            .thenAnswer(inv -> {
                List<Auction> list = inv.getArgument(0);
                List<Map<String, Object>> cards = new ArrayList<>();
                for (Auction a : list) {
                    Map<String, Object> card = new LinkedHashMap<>();
                    card.put("auctionId", a.getId());
                    cards.add(card);
                }
                return cards;
            });

        // Vector giả 3 chiều (đã chuẩn hóa): [đồng hồ, cổ điển, trang sức/trang trí].
        stubEmbeddings(
            List.of(
                emb(SRC, 1f, 0f, 0f),
                emb(SUBMARINER, 0.9f, 0.43589f, 0f),
                emb(LONGINES, 0.8f, 0.6f, 0f),
                emb(RING, 0.5f, 0f, 0.86603f),
                emb(VASE, 0f, 0.2f, 0.9798f)
            )
        );
    }

    @Test
    void ranksByCosinePlusCategoryAndBrandBonus() {
        List<Map<String, Object>> result = service.getSimilar(SRC, null);

        assertThat(result)
            .extracting(c -> c.get("auctionId"))
            .containsExactly(SUBMARINER, LONGINES, RING, VASE);
        assertThat(result)
            .extracting(c -> c.get("similarityMode"))
            .containsOnly(SimilarAuctionService.MODE_CONTENT);
        // Submariner: 0.9 + 0.1 (cùng danh mục) + 0.1 (cùng thương hiệu, " ROLEX " → "rolex").
        assertThat((Double) result.get(0).get("score")).isEqualTo(1.1);
        // Longines: 0.8 + 0.1 (cùng danh mục), khác thương hiệu.
        assertThat((Double) result.get(1).get("score")).isEqualTo(0.9);
        assertThat((Double) result.get(2).get("score")).isEqualTo(0.5);
        assertThat((Double) result.get(3).get("score")).isEqualTo(0.0);
        verifyNoInteractions(popularityRepository);
    }

    @Test
    void limitCutsResultAndIsClamped() {
        assertThat(service.getSimilar(SRC, 2))
            .extracting(c -> c.get("auctionId"))
            .containsExactly(SUBMARINER, LONGINES);
        assertThat(service.getSimilar(SRC, 0)).hasSize(1);
        assertThat(service.getSimilar(SRC, 500)).hasSize(4);
    }

    @Test
    void candidatesWithoutVectorAreSkipped() {
        stubEmbeddings(List.of(emb(SRC, 1f, 0f, 0f), emb(LONGINES, 0.8f, 0.6f, 0f)));

        assertThat(service.getSimilar(SRC, null))
            .extracting(c -> c.get("auctionId"))
            .containsExactly(LONGINES);
    }

    @Test
    void reloadKeepsOldModelWhileNewModelCoversFewerRows() {
        // Đang chuyển mô hình dở dang: mô hình mới (cập nhật gần nhất) mới có 1 dòng, mô hình cũ còn 2 dòng → giữ mô hình cũ.
        stubEmbeddings(
            List.of(
                new ProductEmbedding(SRC + 100, "old-model", "h", new float[] { 1f, 0f, 0f }, NOW.minus(Duration.ofDays(1))),
                new ProductEmbedding(LONGINES + 100, "old-model", "h", new float[] { 0.8f, 0.6f, 0f }, NOW.minus(Duration.ofDays(1))),
                new ProductEmbedding(SUBMARINER + 100, "new-model", "h", new float[] { 1f, 0f, 0f }, NOW)
            )
        );

        service.reload();

        assertThat(service.cachedVectorCount()).isEqualTo(2);
        verify(embeddingRepository).findByModel("old-model");
    }

    @Test
    void reloadDropsInvalidVectorsAndNormalizes() {
        stubEmbeddings(
            List.of(
                emb(SRC, 2f, 0f, 0f), // chưa chuẩn hóa → được chuẩn hóa
                emb(LONGINES, 0.8f, 0.6f, 0f),
                emb(SUBMARINER, Float.NaN, 0f, 0f), // NaN
                emb(RING, 0f, 0f), // sai số chiều
                emb(VASE, 0f, 0f, 0f) // độ dài 0
            )
        );

        service.reload();

        assertThat(service.cachedVectorCount()).isEqualTo(2);
        assertThat(service.getSimilar(SRC, null))
            .extracting(c -> c.get("auctionId"))
            .containsExactly(LONGINES);
    }

    @Test
    void reloadKeepsModelWithMostVectors() {
        stubEmbeddings(
            List.of(
                new ProductEmbedding(SRC + 100, "new-model", "h", new float[] { 1f, 0f, 0f }, NOW),
                new ProductEmbedding(LONGINES + 100, "new-model", "h", new float[] { 0.8f, 0.6f, 0f }, NOW),
                new ProductEmbedding(SUBMARINER + 100, "old-model", "h", new float[] { 1f, 0f, 0f }, NOW.minus(Duration.ofDays(1)))
            )
        );

        service.reload();

        assertThat(service.cachedVectorCount()).isEqualTo(2);
        assertThat(service.getSimilar(SRC, null))
            .extracting(c -> c.get("auctionId"))
            .containsExactly(LONGINES);
    }

    @Test
    void fallsBackToHotAuctionsOfSameCategoryWhenDisabled() {
        properties.getAiRecommend().setEnabled(false);
        stubHot(CAT_WATCH, List.of(hot(LONGINES, 0.7), hot(SRC, 0.6), hot(SUBMARINER, 0.4)));

        List<Map<String, Object>> result = service.getSimilar(SRC, null);

        assertThat(result)
            .extracting(c -> c.get("auctionId"))
            .containsExactly(LONGINES, SUBMARINER);
        assertThat(result)
            .extracting(c -> c.get("similarityMode"))
            .containsOnly(SimilarAuctionService.MODE_FALLBACK);
        assertThat((Double) result.get(0).get("score")).isEqualTo(0.7);
        verifyNoInteractions(embeddingRepository);
    }

    @Test
    void fallsBackWhenSourceHasNoVector() {
        stubEmbeddings(List.of(emb(LONGINES, 0.8f, 0.6f, 0f)));
        stubHot(CAT_WATCH, List.of(hot(SUBMARINER, 0.9)));

        List<Map<String, Object>> result = service.getSimilar(SRC, null);

        assertThat(result)
            .extracting(c -> c.get("auctionId"))
            .containsExactly(SUBMARINER);
        assertThat(result.get(0).get("similarityMode")).isEqualTo(SimilarAuctionService.MODE_FALLBACK);
    }

    @Test
    void unknownAuctionThrowsNotFound() {
        assertThatThrownBy(() -> service.getSimilar(999L, null)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------ đa dạng hóa (MMR)

    private static final long CLONE1 = 15L;
    private static final long CLONE2 = 16L;
    private static final long TISSOT = 18L;

    /** 2 bản gần trùng Submariner (cùng vector, cùng thương hiệu) và 1 đồng hồ Tissot hướng khác. */
    private void addNearDuplicates() {
        add(CLONE1, CAT_WATCH, "Đồng hồ Rolex Submariner 2", "Rolex", "Đồng hồ lặn");
        add(CLONE2, CAT_WATCH, "Đồng hồ Rolex Submariner 3", "Rolex", "Đồng hồ lặn");
        add(TISSOT, CAT_WATCH, "Đồng hồ Tissot PRX", "Tissot", "Đồng hồ thép");
        stubEmbeddings(
            List.of(
                emb(SRC, 1f, 0f, 0f),
                emb(SUBMARINER, 0.9f, 0.43589f, 0f),
                emb(CLONE1, 0.9f, 0.43589f, 0f),
                emb(CLONE2, 0.9f, 0.43589f, 0f),
                emb(TISSOT, 0.88f, -0.475f, 0f),
                emb(LONGINES, 0.8f, 0.6f, 0f),
                emb(RING, 0.5f, 0f, 0.86603f),
                emb(VASE, 0f, 0.2f, 0.9798f)
            )
        );
    }

    @Test
    void diversityPushesNearDuplicatesDown() {
        addNearDuplicates();
        when(contentConfigService.getConfig()).thenReturn(new ContentConfig(0.1, 0.1, 10, 0.7, 50));

        List<Map<String, Object>> result = service.getSimilar(SRC, 3);

        // Theo điểm: SUBMARINER, CLONE1, CLONE2 (cùng 1.1). MMR đưa Tissot (0.98, khác hướng) lên vị trí 2.
        assertThat(result)
            .extracting(c -> c.get("auctionId"))
            .containsExactly(SUBMARINER, TISSOT, CLONE1);
        // score trả về vẫn là điểm liên quan.
        assertThat((Double) result.get(1).get("score")).isEqualTo(0.98);
    }

    @Test
    void lambdaOneKeepsScoreOrder() {
        addNearDuplicates();

        assertThat(service.getSimilar(SRC, 3))
            .extracting(c -> c.get("auctionId"))
            .containsExactly(SUBMARINER, CLONE1, CLONE2);
        assertThat(service.getSimilar(SRC, null))
            .extracting(c -> c.get("auctionId"))
            .containsExactly(SUBMARINER, CLONE1, CLONE2, TISSOT, LONGINES, RING, VASE);
    }

    @Test
    void normalizeBrandIgnoresCaseAndWhitespace() {
        assertThat(SimilarAuctionService.normalizeBrand(" Patek  Philippe ")).isEqualTo("patekphilippe");
        assertThat(SimilarAuctionService.normalizeBrand("  ")).isNull();
        assertThat(SimilarAuctionService.normalizeBrand(null)).isNull();
    }

    // ------------------------------------------------------------------ helpers

    private void add(long auctionId, long categoryId, String name, String brand, String description) {
        Product p = new Product();
        p.setId(auctionId + 100);
        p.setCategoryId(categoryId);
        p.setProductInformation(ProductInfoFormat.compose(name, brand, null, null, description));
        p.setApprovalStatus("APPROVED");
        products.put(p.getId(), p);

        Auction a = new Auction();
        a.setId(auctionId);
        a.setProductId(p.getId());
        a.setStatus("ACTIVE");
        a.setEndAt(NOW.plus(Duration.ofHours(2)));
        auctions.put(auctionId, a);
    }

    /** Giả lập bảng product_embedding: findAllStates (đếm theo mô hình) + findByModel. */
    private void stubEmbeddings(List<ProductEmbedding> rows) {
        lenient()
            .when(embeddingRepository.findAllStates())
            .thenAnswer(inv -> rows.stream().map(SimilarAuctionServiceTest::state).toList());
        lenient()
            .when(embeddingRepository.findByModel(anyString()))
            .thenAnswer(inv ->
                rows
                    .stream()
                    .filter(e -> e.getModel().equals(inv.getArgument(0)))
                    .toList()
            );
    }

    private static ProductEmbeddingRepository.EmbeddingStateProjection state(ProductEmbedding e) {
        return new ProductEmbeddingRepository.EmbeddingStateProjection() {
            @Override
            public Long getProductId() {
                return e.getProductId();
            }

            @Override
            public String getModel() {
                return e.getModel();
            }

            @Override
            public String getSourceHash() {
                return e.getSourceHash();
            }
        };
    }

    private static ProductEmbedding emb(long auctionId, float... vector) {
        return new ProductEmbedding(auctionId + 100, "test-model", "hash", vector, NOW);
    }

    private static HotAuctionScore hot(long auctionId, double score) {
        return new HotAuctionScore(auctionId, CAT_WATCH, score, 0, 0, 0);
    }

    private void stubHot(long categoryId, List<HotAuctionScore> rows) {
        when(popularityConfigService.getConfig()).thenReturn(new PopularityConfig(1, 1, 4, 10));
        when(popularityRepository.findHotAuctions(eq(NOW), anyDouble(), anyDouble(), anyDouble(), eq(categoryId), anyInt())).thenReturn(
            rows
        );
        when(auctionRepository.findAllById(anyIterable())).thenAnswer(inv -> {
            List<Auction> found = new ArrayList<>();
            ((Collection<Long>) inv.getArgument(0)).forEach(id -> {
                if (auctions.containsKey(id)) {
                    found.add(auctions.get(id));
                }
            });
            return found;
        });
    }
}
