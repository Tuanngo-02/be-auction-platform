package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Auction;
import com.auction.system.domain.Product;
import com.auction.system.domain.User;
import com.auction.system.domain.UserInterestEmbedding;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.PersonalRecommendationRepository;
import com.auction.system.repository.PersonalRecommendationRepository.UserEventRow;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.CategoryAffinityConfigService.CategoryAffinityConfig;
import com.auction.system.service.CategoryAffinityService.ExploreCategory;
import com.auction.system.service.PersonalConfigService.PersonalConfig;
import com.auction.system.service.PersonalRecommendationService.ForYouResult;
import com.auction.system.service.PersonalRecommendationService.HistoryItem;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class PersonalRecommendationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final String LOGIN = "bidder";
    private static final long USER_ID = 7L;
    private static final long CAT_WATCH = 1L;
    private static final long CAT_MUSIC = 2L;
    private static final long CAT_DECOR = 3L;

    // Phiên (mã sản phẩm = mã phiên + 100). W1, W2: đồng hồ đã bid; G1: guitar vừa xem.
    private static final long W1 = 11L;
    private static final long W2 = 12L;
    private static final long G1 = 13L;
    // Ứng viên mới.
    private static final long W3 = 21L;
    private static final long G2 = 22L;
    private static final long VASE = 23L;
    // Phiên hot (không có vector).
    private static final long HOT1 = 31L;
    private static final long HOT2 = 32L;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PersonalRecommendationRepository personalRepository;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private UserInterestEmbeddingRepository interestEmbeddingRepository;

    @Mock
    private ProductVectorCache vectorCache;

    @Mock
    private PersonalConfigService configService;

    @Mock
    private PopularityService popularityService;

    @Mock
    private PublicAuctionService publicAuctionService;

    @Mock
    private CategoryAffinityService categoryAffinityService;

    @Mock
    private CategoryAffinityConfigService affinityConfigService;

    private final ApplicationProperties properties = new ApplicationProperties();
    private final Map<Long, Auction> auctions = new LinkedHashMap<>();
    private final Map<Long, Product> products = new LinkedHashMap<>();
    private final Map<Long, float[]> vectors = new LinkedHashMap<>();
    private final Set<Long> excluded = new HashSet<>();
    private final User user = new User();
    private PersonalRecommendationService service;

    @BeforeEach
    void setUp() {
        properties.getAiRecommend().setEnabled(true);
        service = new PersonalRecommendationService(
            userRepository,
            personalRepository,
            auctionRepository,
            productRepository,
            interestEmbeddingRepository,
            vectorCache,
            configService,
            popularityService,
            publicAuctionService,
            categoryAffinityService,
            affinityConfigService,
            properties
        );
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));

        user.setId(USER_ID);
        user.setLogin(LOGIN);

        // Vector giả 3 chiều (đã chuẩn hóa): [đồng hồ, nhạc cụ, trang trí].
        add(W1, CAT_WATCH, "Đồng hồ Rolex Datejust", "Rolex", 1f, 0f, 0f);
        add(W2, CAT_WATCH, "Đồng hồ Omega Seamaster", "Omega", 0.98f, 0.199f, 0f);
        add(G1, CAT_MUSIC, "Đàn guitar Yamaha", "Yamaha", 0f, 1f, 0f);
        add(W3, CAT_WATCH, "Đồng hồ Longines Master", "Longines", 0.95f, 0.1f, 0.296f);
        add(G2, CAT_MUSIC, "Đàn guitar Fender", "Fender", 0.05f, 0.9987f, 0f);
        add(VASE, CAT_DECOR, "Bình gốm Bát Tràng", "", 0f, 0f, 1f);
        add(HOT1, CAT_DECOR, "Tranh sơn mài", "", null);
        add(HOT2, CAT_DECOR, "Tượng đồng", "", null);

        lenient().when(userRepository.findOneByLogin(LOGIN)).thenReturn(Optional.of(user));
        lenient().when(configService.getConfig()).thenReturn(PersonalConfig.defaults());
        // Mặc định: khám phá bật (2 chỗ ở vị trí 4, 8) nhưng chưa có liên kết danh mục nào.
        lenient().when(affinityConfigService.getConfig()).thenReturn(CategoryAffinityConfig.defaults());
        lenient()
            .when(categoryAffinityService.exploreCategories(anyMap(), any(CategoryAffinityConfig.class)))
            .thenReturn(List.of());
        lenient().when(personalRepository.findExcludedAuctionIds(USER_ID)).thenReturn(excluded);
        lenient()
            .when(personalRepository.findRecentEvents(eq(USER_ID), anyInt()))
            .thenReturn(List.of());
        lenient()
            .when(vectorCache.vectorOf(anyLong()))
            .thenAnswer(inv -> vectors.get((Long) inv.getArgument(0)));
        lenient().when(vectorCache.model()).thenReturn("test-model");
        lenient()
            .when(auctionRepository.findAllById(anyIterable()))
            .thenAnswer(inv -> {
                List<Auction> found = new ArrayList<>();
                ((Iterable<Long>) inv.getArgument(0)).forEach(id -> {
                    if (auctions.containsKey(id)) {
                        found.add(auctions.get(id));
                    }
                });
                return found;
            });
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
        // Mọi phiên đều ACTIVE (lọc trạng thái nằm trong Specification, kiểm tra ở IT).
        lenient()
            .when(auctionRepository.findAll(any(Specification.class)))
            .thenAnswer(inv -> List.copyOf(auctions.values()));
        lenient()
            .when(publicAuctionService.buildAuctionCards(anyList()))
            .thenAnswer(inv -> {
                List<Map<String, Object>> cards = new ArrayList<>();
                for (Auction a : (List<Auction>) inv.getArgument(0)) {
                    Map<String, Object> card = new LinkedHashMap<>();
                    card.put("auctionId", a.getId());
                    cards.add(card);
                }
                return cards;
            });
        lenient()
            .when(popularityService.getHotAuctions(isNull(), anyInt()))
            .thenAnswer(inv -> {
                List<Map<String, Object>> cards = new ArrayList<>();
                int rank = 1;
                for (long id : new long[] { HOT1, W1, HOT2, VASE }) {
                    Map<String, Object> card = new LinkedHashMap<>();
                    card.put("auctionId", id);
                    card.put("rank", rank++);
                    cards.add(card);
                }
                return cards;
            });
    }

    @Test
    void twoWatchBidsOutweighOneRecentGuitarView() {
        // Bid 2 đồng hồ, sau đó xem 1 cây guitar (hành động mới nhất).
        events(event(W1, "BID", 30), event(W2, "BID", 20), event(G1, "VIEW", 5));
        excluded.addAll(List.of(W1, W2));

        ForYouResult result = service.getForYou(LOGIN, 3);

        assertThat(result.source()).isEqualTo(PersonalRecommendationService.SOURCE_HISTORY);
        assertThat(ids(result)).first().isEqualTo(W3);
        assertThat(ids(result)).containsExactly(W3, G2, G1);
    }

    @Test
    void auctionsAlreadyBidOrWatchedAreNotRecommended() {
        events(event(W1, "BID", 30), event(W2, "WATCH", 20), event(G1, "VIEW", 5));
        excluded.addAll(List.of(W1, W2));

        assertThat(ids(service.getForYou(LOGIN, 10)))
            .doesNotContain(W1, W2)
            .contains(W3, G2, G1, VASE);
    }

    @Test
    void manyViewsOfOneAuctionCountAsOneHistoryItem() {
        List<UserEventRow> rows = new ArrayList<>();
        rows.add(event(W1, "BID", 70));
        for (int i = 0; i < 10; i++) {
            rows.add(event(G1, "VIEW", 60 - i));
        }

        List<HistoryItem> history = PersonalRecommendationService.mergeHistory(rows, PersonalConfig.defaults());

        assertThat(history).extracting(HistoryItem::auctionId).containsExactly(G1, W1);
        assertThat(history.get(0).weight()).isEqualTo(1.0);
        assertThat(history.get(1).weight()).isEqualTo(5.0);
    }

    @Test
    void auctionTakesMaxWeightOfItsActions() {
        List<HistoryItem> history = PersonalRecommendationService.mergeHistory(
            List.of(event(W1, "VIEW", 30), event(W1, "BID", 20), event(W1, "VIEW", 10)),
            PersonalConfig.defaults()
        );

        assertThat(history).singleElement().extracting(HistoryItem::weight).isEqualTo(5.0);
    }

    @Test
    void unwatchCancelsEarlierWatch() {
        List<HistoryItem> history = PersonalRecommendationService.mergeHistory(
            List.of(
                event(W1, "WATCH", 30),
                event(W1, "UNWATCH", 20),
                event(W2, "WATCH", 15),
                event(W2, "UNWATCH", 10),
                event(W2, "VIEW", 5)
            ),
            PersonalConfig.defaults()
        );

        assertThat(history).extracting(HistoryItem::auctionId).containsExactly(W2);
        assertThat(history.get(0).weight()).isEqualTo(1.0);
    }

    @Test
    void historyIsCappedAtMaxHistory() {
        List<UserEventRow> rows = new ArrayList<>();
        for (long id = 100; id < 115; id++) {
            rows.add(event(id, "VIEW", 200 - id));
        }

        List<HistoryItem> history = PersonalRecommendationService.mergeHistory(rows, PersonalConfig.defaults());

        assertThat(history).hasSize(10);
        assertThat(history.get(0).auctionId()).isEqualTo(114L);
    }

    @Test
    void usesInterestsWhenNoHistory() {
        user.setInterests(InterestsCodec.encodeDone(List.of(CAT_DECOR), "bình gốm", NOW));
        when(interestEmbeddingRepository.findById(USER_ID)).thenReturn(
            Optional.of(new UserInterestEmbedding(USER_ID, "test-model", "h", new float[] { 0f, 0.1f, 0.995f }, NOW))
        );

        ForYouResult result = service.getForYou(LOGIN, 2);

        assertThat(result.source()).isEqualTo(PersonalRecommendationService.SOURCE_INTERESTS);
        assertThat(ids(result)).containsExactly(VASE, W3);
    }

    @Test
    void interestsWithOtherModelAreIgnored() {
        user.setInterests(InterestsCodec.encodeDone(List.of(CAT_DECOR), null, NOW));
        when(interestEmbeddingRepository.findById(USER_ID)).thenReturn(
            Optional.of(new UserInterestEmbedding(USER_ID, "old-model", "h", new float[] { 0f, 0f, 1f }, NOW))
        );

        assertThat(service.getForYou(LOGIN, 2).source()).isEqualTo(PersonalRecommendationService.SOURCE_POPULAR);
    }

    @Test
    void skippedInterestsWithoutHistoryFallBackToPopular() {
        user.setInterests(InterestsCodec.encodeSkipped(NOW));
        excluded.add(W1);

        ForYouResult result = service.getForYou(LOGIN, 3);

        assertThat(result.source()).isEqualTo(PersonalRecommendationService.SOURCE_POPULAR);
        // Phiên hot, bỏ W1 (đã bid).
        assertThat(ids(result)).containsExactly(HOT1, HOT2, VASE);
        assertThat(result.items()).allSatisfy(c -> assertThat(c.get("score")).isNull());
        verifyNoInteractions(interestEmbeddingRepository);
    }

    @Test
    void disabledAiRecommendReturnsPopular() {
        properties.getAiRecommend().setEnabled(false);

        assertThat(service.getForYou(LOGIN, 2).source()).isEqualTo(PersonalRecommendationService.SOURCE_POPULAR);
        verifyNoInteractions(vectorCache);
    }

    @Test
    void fillsWithHotAuctionsWhenNotEnoughCandidates() {
        events(event(W1, "BID", 30));
        excluded.addAll(List.of(W1, W2));
        // Chỉ còn W3 và G2 có vector.
        vectors.remove(VASE + 100);
        vectors.remove(G1 + 100);

        ForYouResult result = service.getForYou(LOGIN, 4);

        assertThat(result.source()).isEqualTo(PersonalRecommendationService.SOURCE_HISTORY);
        assertThat(ids(result)).containsExactly(W3, G2, HOT1, HOT2);
        assertThat(result.items().get(0).get("score")).isNotNull();
        assertThat(result.items().get(2).get("score")).isNull();
    }

    // ------------------------------------------------------------------ khám phá theo danh mục liên quan

    private static final long CAT_CAMERA = 4L;
    private static final long CAT_JEWEL = 5L;
    private static final long CAM1 = 51L;
    private static final long CAM2 = 52L;
    private static final long RING = 61L;

    /** Sàn có 9 phiên đồng hồ (ngoài W1), 2 máy ảnh, 1 nhẫn; người dùng chỉ theo dõi đồng hồ W1. */
    private void watchOnlyUser() {
        for (long id = 41; id <= 47; id++) {
            add(id, CAT_WATCH, "Đồng hồ " + id, "Seiko", 0.97f, 0.05f, 0.24f);
        }
        add(CAM1, CAT_CAMERA, "Máy ảnh film Canon AE-1", "Canon", 0.6f, 0f, 0.8f);
        add(CAM2, CAT_CAMERA, "Máy ảnh Nikon FM2", "Nikon", 0.3f, 0.1f, 0.95f);
        add(RING, CAT_JEWEL, "Nhẫn vàng trắng", "PNJ", 0.4f, 0f, 0.92f);
        events(event(W1, "WATCH", 30));
        excluded.add(W1);
    }

    private void linkWatchToCameraAndJewelry() {
        lenient()
            .when(categoryAffinityService.exploreCategories(eq(Map.of(CAT_WATCH, 1.0)), any(CategoryAffinityConfig.class)))
            .thenReturn(
                List.of(
                    new ExploreCategory(CAT_CAMERA, "Máy ảnh", 0.67, CAT_WATCH, "Đồng hồ"),
                    new ExploreCategory(CAT_JEWEL, "Trang sức", 0.33, CAT_WATCH, "Đồng hồ")
                )
            );
    }

    private static List<Object> reasons(ForYouResult result) {
        return result
            .items()
            .stream()
            .map(c -> c.get("reason"))
            .toList();
    }

    @Test
    void watchOnlyUserGetsCameraAtPosition4AndJewelryAtPosition8() {
        watchOnlyUser();
        linkWatchToCameraAndJewelry();

        ForYouResult result = service.getForYou(LOGIN, 10);

        assertThat(result.source()).isEqualTo(PersonalRecommendationService.SOURCE_HISTORY);
        assertThat(result.items()).hasSize(10);
        // Trong 2 máy ảnh, CAM1 gần gu đồng hồ hơn (cosine 0.6 > 0.3).
        Map<String, Object> fourth = result.items().get(3);
        assertThat(fourth.get("auctionId")).isEqualTo(CAM1);
        assertThat(fourth.get("reason")).isEqualTo("EXPLORE");
        assertThat(fourth.get("exploreFrom")).isEqualTo("Đồng hồ");
        Map<String, Object> eighth = result.items().get(7);
        assertThat(eighth.get("auctionId")).isEqualTo(RING);
        assertThat(eighth.get("reason")).isEqualTo("EXPLORE");
        assertThat(reasons(result)).filteredOn("PERSONAL"::equals).hasSize(8);
        assertThat(result.items())
            .filteredOn(c -> "PERSONAL".equals(c.get("reason")))
            .allSatisfy(c -> assertThat(c).doesNotContainKey("exploreFrom"));
        assertThat(ids(result)).doesNotHaveDuplicates().doesNotContain(CAM2);
    }

    @Test
    void noCategoryLinksKeepsTenPersonalItems() {
        watchOnlyUser();

        ForYouResult result = service.getForYou(LOGIN, 10);

        assertThat(result.items()).hasSize(10);
        assertThat(reasons(result)).containsOnly("PERSONAL");
    }

    @Test
    void popularSourceHasNoExplore() {
        user.setInterests(InterestsCodec.encodeSkipped(NOW));

        ForYouResult result = service.getForYou(LOGIN, 10);

        assertThat(result.source()).isEqualTo(PersonalRecommendationService.SOURCE_POPULAR);
        assertThat(reasons(result)).containsOnly("PERSONAL");
        verifyNoInteractions(categoryAffinityService, affinityConfigService);
    }

    @Test
    void exploreSkipsInteractedAndMainListAuctions() {
        watchOnlyUser();
        linkWatchToCameraAndJewelry();
        excluded.add(CAM1); // đã bid / theo dõi máy ảnh CAM1

        ForYouResult result = service.getForYou(LOGIN, 10);

        // Xếp theo cosine: RING (0.4) trước CAM2 (0.3).
        assertThat(result.items().get(3).get("auctionId")).isEqualTo(RING);
        assertThat(result.items().get(7).get("auctionId")).isEqualTo(CAM2);
        assertThat(ids(result)).doesNotContain(W1, CAM1).doesNotHaveDuplicates();
        List<Object> explore = result
            .items()
            .stream()
            .filter(c -> "EXPLORE".equals(c.get("reason")))
            .map(c -> c.get("auctionId"))
            .toList();
        List<Object> personal = result
            .items()
            .stream()
            .filter(c -> "PERSONAL".equals(c.get("reason")))
            .map(c -> c.get("auctionId"))
            .toList();
        assertThat(explore).doesNotContainAnyElementsOf(personal);
    }

    @Test
    void zeroExploreSlotsBehavesLikeBefore() {
        watchOnlyUser();
        ForYouResult withoutLinks = service.getForYou(LOGIN, 10);

        linkWatchToCameraAndJewelry();
        when(affinityConfigService.getConfig()).thenReturn(new CategoryAffinityConfig(0, List.of(4, 8), 3, 0.05, 2, 90, 0.2));
        ForYouResult zeroSlots = service.getForYou(LOGIN, 10);

        assertThat(ids(zeroSlots)).isEqualTo(ids(withoutLinks));
        assertThat(reasons(zeroSlots)).containsOnly("PERSONAL");
        verify(categoryAffinityService, times(1)).exploreCategories(anyMap(), any(CategoryAffinityConfig.class));
    }

    @Test
    void smallListOnlyUsesPositionsThatFit() {
        watchOnlyUser();
        linkWatchToCameraAndJewelry();

        ForYouResult result = service.getForYou(LOGIN, 5);

        assertThat(result.items()).hasSize(5);
        assertThat(result.items().get(3).get("auctionId")).isEqualTo(CAM1);
        assertThat(reasons(result)).filteredOn("EXPLORE"::equals).hasSize(1);
    }

    @Test
    void mergeFillsExploreSlotsWithMainWhenNoExploreLeft() {
        List<Map<String, Object>> main = new ArrayList<>();
        for (long id = 1; id <= 6; id++) {
            main.add(new LinkedHashMap<>(Map.of("auctionId", id)));
        }
        List<Map<String, Object>> explore = List.of(new LinkedHashMap<>(Map.of("auctionId", 99L)));

        List<Map<String, Object>> merged = PersonalRecommendationService.mergeExplore(main, explore, List.of(4, 8), 6);

        assertThat(merged)
            .extracting(c -> c.get("auctionId"))
            .containsExactly(1L, 2L, 3L, 99L, 4L, 5L);
    }

    // ------------------------------------------------------------------ helpers

    private void add(long auctionId, long categoryId, String name, String brand, float... vector) {
        Product p = new Product();
        p.setId(auctionId + 100);
        p.setCategoryId(categoryId);
        p.setProductInformation(ProductInfoFormat.compose(name, brand, null, null, ""));
        products.put(p.getId(), p);
        Auction a = new Auction();
        a.setId(auctionId);
        a.setProductId(p.getId());
        a.setStatus("ACTIVE");
        a.setEndAt(NOW.plus(Duration.ofHours(3)));
        auctions.put(auctionId, a);
        if (vector != null) {
            vectors.put(p.getId(), vector);
        }
    }

    private void events(UserEventRow... rows) {
        when(personalRepository.findRecentEvents(eq(USER_ID), anyInt())).thenReturn(List.of(rows));
    }

    /** Sự kiện cách hiện tại {@code minutesAgo} phút (truyền theo thứ tự cũ → mới). */
    private static UserEventRow event(long auctionId, String type, long minutesAgo) {
        return new UserEventRow(auctionId, type, NOW.minus(Duration.ofMinutes(minutesAgo)));
    }

    private static List<Object> ids(ForYouResult result) {
        return result
            .items()
            .stream()
            .map(c -> c.get("auctionId"))
            .toList();
    }
}
