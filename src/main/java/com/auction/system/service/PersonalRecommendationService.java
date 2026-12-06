package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Auction;
import com.auction.system.domain.Product;
import com.auction.system.domain.User;
import com.auction.system.domain.UserInterestEmbedding;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.BidRepository;
import com.auction.system.repository.PersonalRecommendationRepository;
import com.auction.system.repository.PersonalRecommendationRepository.UserEventRow;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.CategoryAffinityConfigService.CategoryAffinityConfig;
import com.auction.system.service.CategoryAffinityService.ExploreCategory;
import com.auction.system.service.PersonalConfigService.PersonalConfig;
import com.auction.system.service.dto.InterestsDTO;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Dành cho bạn": gợi ý phiên ACTIVE theo lịch sử hành vi, hoặc theo sở thích chọn lần đầu, hoặc "Phiên hot".
 *
 * <pre>
 * p     = normalize( Σ w_act × 0.5^(k / H) × vector(sản phẩm của phiên k) )   k = 0 là phiên gần nhất, tối đa N phiên
 * score = dot(p, vector) + w_category × ưa_danh_mục + w_brand × ưa_thương_hiệu + w_price × exp(−z²/2)
 * z     = (ln giá_hiện_tại − μ) / σ        μ, σ: trung bình / độ lệch chuẩn có trọng số của ln(giá) trong lịch sử
 * </pre>
 *
 * <ul>
 *   <li>Gộp theo phiên: mỗi phiên lấy trọng số lớn nhất trong các hành động; UNWATCH hủy các WATCH trước đó.</li>
 *   <li>ưa_danh_mục / ưa_thương_hiệu: tỉ lệ (w_act × 0.5^(k/H)) của danh mục / thương hiệu trong lịch sử.</li>
 *   <li>Loại phiên người dùng đã bid, đăng ký / đặt cọc, đang theo dõi và phiên của chính họ. Thiếu thì bù bằng "Phiên hot".</li>
 *   <li>Tầm giá (chỉ nguồn HISTORY): giá hiện tại = bid hợp lệ cao nhất, chưa có bid thì giá khởi điểm. Cần ít nhất
 *       {@code personal.price.min_items} phiên có giá; σ không nhỏ hơn {@code personal.price.min_sigma}.</li>
 *   <li>Đa dạng: lấy {@code personal.diversity.pool_size} phiên điểm cao nhất rồi chọn lại bằng MMR
 *       ({@code personal.diversity.lambda}, xem {@link MmrReranker}) trước khi chèn thẻ khám phá.</li>
 *   <li>Khám phá (nguồn HISTORY / INTERESTS): {@code cf.category.explore_slots} chỗ ở {@code cf.category.explore_positions} dành cho
 *       phiên thuộc danh mục liên quan mà người dùng chưa thích (xem {@link CategoryAffinityService}), mỗi danh mục tối đa 1 phiên,
 *       chọn phiên gần vector sở thích nhất. Thiếu thì trả chỗ lại cho danh sách chính.</li>
 *   <li>Mỗi thẻ có {@code reason} = PERSONAL / EXPLORE; thẻ EXPLORE có thêm {@code exploreFrom} (tên danh mục gốc).</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class PersonalRecommendationService {

    public static final String SOURCE_HISTORY = "HISTORY";
    public static final String SOURCE_INTERESTS = "INTERESTS";
    public static final String SOURCE_POPULAR = "POPULAR";

    public static final String REASON_PERSONAL = "PERSONAL";
    public static final String REASON_EXPLORE = "EXPLORE";

    private static final String BID_VALID = "VALID";

    /** Số sự kiện gần nhất đọc từ user_event trước khi gộp theo phiên. */
    static final int EVENT_SCAN_LIMIT = 500;

    /** Kết quả trả cho API. */
    public record ForYouResult(String source, List<Map<String, Object>> items) {}

    /** Vector sở thích + mức ưa danh mục / thương hiệu. */
    /** {@code priceMu}, {@code priceSigma}: tầm giá ln(VNĐ) của người dùng; null = không chấm điểm giá. */
    record Profile(
        String source,
        float[] vector,
        Map<Long, Double> categoryPref,
        Map<String, Double> brandPref,
        Double priceMu,
        Double priceSigma
    ) {}

    /** Một phiên trong lịch sử sau khi gộp. */
    record HistoryItem(Long auctionId, double weight, Instant lastAt) {}

    /** Phiên ACTIVE + sản phẩm của chúng, nạp MỘT lần mỗi request rồi dùng chung cho danh sách chính và khám phá. */
    record ActivePool(List<Auction> auctions, Map<Long, Product> products) {}

    private final UserRepository userRepository;
    private final PersonalRecommendationRepository personalRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final BidRepository bidRepository;
    private final UserInterestEmbeddingRepository interestEmbeddingRepository;
    private final ProductVectorCache vectorCache;
    private final PersonalConfigService configService;
    private final PopularityService popularityService;
    private final PublicAuctionService publicAuctionService;
    private final CategoryAffinityService categoryAffinityService;
    private final CategoryAffinityConfigService affinityConfigService;
    private final ApplicationProperties.AiRecommend props;
    private Clock clock = Clock.systemUTC();

    public PersonalRecommendationService(
        UserRepository userRepository,
        PersonalRecommendationRepository personalRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        BidRepository bidRepository,
        UserInterestEmbeddingRepository interestEmbeddingRepository,
        ProductVectorCache vectorCache,
        PersonalConfigService configService,
        PopularityService popularityService,
        PublicAuctionService publicAuctionService,
        CategoryAffinityService categoryAffinityService,
        CategoryAffinityConfigService affinityConfigService,
        ApplicationProperties applicationProperties
    ) {
        this.userRepository = userRepository;
        this.personalRepository = personalRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.bidRepository = bidRepository;
        this.interestEmbeddingRepository = interestEmbeddingRepository;
        this.vectorCache = vectorCache;
        this.configService = configService;
        this.popularityService = popularityService;
        this.publicAuctionService = publicAuctionService;
        this.categoryAffinityService = categoryAffinityService;
        this.affinityConfigService = affinityConfigService;
        this.props = applicationProperties.getAiRecommend();
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    /**
     * @param limit null = {@code personal.top_size}; giới hạn trong [1, 50]
     */
    public ForYouResult getForYou(String login, Integer limit) {
        User user = userRepository.findOneByLogin(login).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản"));
        PersonalConfig cfg = configService.getConfig();
        int size = Math.clamp(limit == null ? cfg.topSize() : limit, 1, PersonalConfigService.MAX_TOP_SIZE);
        Set<Long> excluded = personalRepository.findExcludedAuctionIds(user.getId());

        Profile profile = props.isEnabled() ? buildProfile(user, cfg) : null;
        if (profile == null) {
            return new ForYouResult(SOURCE_POPULAR, markPersonal(popularFill(List.of(), excluded, size)));
        }

        ActivePool pool = activePool();
        List<Map<String, Object>> items = new ArrayList<>(rankCandidates(profile, cfg, excluded, size, pool));
        if (items.size() < size) {
            items.addAll(popularFill(items, excluded, size - items.size()));
        }
        markPersonal(items);

        CategoryAffinityConfig affinityCfg = affinityConfigService.getConfig();
        List<Integer> positions = explorePositions(affinityCfg, size);
        if (positions.isEmpty()) {
            return new ForYouResult(profile.source(), items);
        }
        // Danh sách chính chỉ giữ size − slots phiên; phần còn lại dùng để bù khi thiếu phiên khám phá.
        Set<Long> blocked = new HashSet<>(excluded);
        items.subList(0, Math.max(0, items.size() - positions.size())).forEach(c -> {
            if (c.get("auctionId") instanceof Long id) {
                blocked.add(id);
            }
        });
        List<Map<String, Object>> explore = pickExplore(profile, affinityCfg, blocked, positions.size(), pool);
        return new ForYouResult(profile.source(), mergeExplore(items, explore, positions, size));
    }

    // ------------------------------------------------------------------ Khám phá

    /** Vị trí khám phá dùng được với kích thước danh sách hiện tại (tối đa explore_slots vị trí ≤ size). */
    static List<Integer> explorePositions(CategoryAffinityConfig cfg, int size) {
        if (cfg.exploreSlots() <= 0) {
            return List.of();
        }
        return cfg
            .explorePositions()
            .stream()
            .filter(p -> p >= 2 && p <= size)
            .limit(cfg.exploreSlots())
            .toList();
    }

    /**
     * Phiên khám phá: ACTIVE, thuộc danh mục khám phá, chưa bị chặn; xếp theo cosine với vector sở thích
     * (= dot, cùng độ đo với danh sách chính vì vector đã chuẩn hóa L2), mỗi danh mục tối đa 1 phiên, lấy {@code slots} phiên.
     */
    List<Map<String, Object>> pickExplore(
        Profile profile,
        CategoryAffinityConfig affinityCfg,
        Set<Long> blocked,
        int slots,
        ActivePool pool
    ) {
        List<ExploreCategory> categories = categoryAffinityService.exploreCategories(profile.categoryPref(), affinityCfg);
        if (categories.isEmpty() || slots <= 0) {
            return List.of();
        }
        Map<Long, ExploreCategory> byId = new HashMap<>();
        categories.forEach(c -> byId.put(c.categoryId(), c));

        List<Auction> candidates = pool
            .auctions()
            .stream()
            .filter(a -> !blocked.contains(a.getId()))
            .toList();
        Map<Long, Product> products = pool.products();
        Map<Long, Double> cosine = new HashMap<>();
        List<Auction> scored = new ArrayList<>();
        for (Auction a : candidates) {
            Product p = products.get(a.getProductId());
            if (p == null || p.getCategoryId() == null || !byId.containsKey(p.getCategoryId())) {
                continue;
            }
            float[] vec = vectorCache.vectorOf(p.getId());
            if (vec == null || vec.length != profile.vector().length) {
                continue;
            }
            cosine.put(a.getId(), ProductVectorCache.dot(profile.vector(), vec));
            scored.add(a);
        }
        scored.sort(
            Comparator.comparingDouble((Auction a) -> cosine.get(a.getId()))
                .reversed()
                .thenComparing(Auction::getId, Comparator.naturalOrder())
        );

        List<Auction> picked = new ArrayList<>();
        List<ExploreCategory> pickedFrom = new ArrayList<>();
        Set<Long> usedCategories = new HashSet<>();
        for (Auction a : scored) {
            Long categoryId = products.get(a.getProductId()).getCategoryId();
            if (!usedCategories.add(categoryId)) {
                continue;
            }
            picked.add(a);
            pickedFrom.add(byId.get(categoryId));
            if (picked.size() >= slots) {
                break;
            }
        }
        if (picked.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> cards = publicAuctionService.buildAuctionCards(picked);
        List<Map<String, Object>> result = new ArrayList<>(cards.size());
        for (int i = 0; i < cards.size(); i++) {
            Map<String, Object> card = new LinkedHashMap<>(cards.get(i));
            card.put("score", Math.round(cosine.getOrDefault(picked.get(i).getId(), 0d) * 10000d) / 10000d);
            card.put("reason", REASON_EXPLORE);
            card.put("exploreFrom", pickedFrom.get(i).fromCategoryName());
            result.add(card);
        }
        return result;
    }

    /**
     * Chèn phiên khám phá vào các vị trí (1-based); vị trí khác lấy lần lượt từ danh sách chính (bỏ phiên trùng với khám phá).
     * Thiếu phiên khám phá thì danh sách chính bù vào; thiếu phiên chính thì phiên khám phá còn lại xếp tiếp.
     */
    static List<Map<String, Object>> mergeExplore(
        List<Map<String, Object>> main,
        List<Map<String, Object>> explore,
        List<Integer> positions,
        int size
    ) {
        Set<Object> exploreIds = new HashSet<>();
        explore.forEach(c -> exploreIds.add(c.get("auctionId")));
        ArrayDeque<Map<String, Object>> mainQueue = new ArrayDeque<>();
        main.stream()
            .filter(c -> !exploreIds.contains(c.get("auctionId")))
            .forEach(mainQueue::add);
        ArrayDeque<Map<String, Object>> exploreQueue = new ArrayDeque<>(explore);
        Set<Integer> slots = new HashSet<>(positions);

        List<Map<String, Object>> result = new ArrayList<>();
        while (result.size() < size && (!mainQueue.isEmpty() || !exploreQueue.isEmpty())) {
            int position = result.size() + 1;
            if (slots.contains(position) && !exploreQueue.isEmpty()) {
                result.add(exploreQueue.poll());
            } else if (!mainQueue.isEmpty()) {
                result.add(mainQueue.poll());
            } else {
                result.add(exploreQueue.poll());
            }
        }
        return result;
    }

    private static List<Map<String, Object>> markPersonal(List<Map<String, Object>> items) {
        items.forEach(c -> c.put("reason", REASON_PERSONAL));
        return items;
    }

    // ------------------------------------------------------------------ Hồ sơ sở thích

    /** HISTORY nếu đủ lịch sử có vector, sau đó INTERESTS nếu có vector sở thích; null = không có gì (POPULAR). */
    Profile buildProfile(User user, PersonalConfig cfg) {
        List<HistoryItem> history = mergeHistory(personalRepository.findRecentEvents(user.getId(), EVENT_SCAN_LIMIT), cfg);
        if (history.size() >= cfg.minActions()) {
            Profile fromHistory = profileFromHistory(history, cfg);
            if (fromHistory != null) {
                return fromHistory;
            }
        }
        return profileFromInterests(user);
    }

    /** Gộp sự kiện (cũ → mới) theo phiên, sắp theo hành động gần nhất, lấy N phiên đầu. */
    static List<HistoryItem> mergeHistory(List<UserEventRow> events, PersonalConfig cfg) {
        Map<Long, List<UserEventRow>> byAuction = new LinkedHashMap<>();
        for (UserEventRow e : events) {
            List<UserEventRow> list = byAuction.computeIfAbsent(e.auctionId(), id -> new ArrayList<>());
            if (UserEventService.UNWATCH.equals(e.eventType())) {
                list.removeIf(x -> UserEventService.WATCH.equals(x.eventType()));
            } else if (cfg.eventWeight(e.eventType()) > 0) {
                list.add(e);
            }
        }
        List<HistoryItem> items = new ArrayList<>();
        byAuction.forEach((auctionId, list) -> {
            if (list.isEmpty()) {
                return;
            }
            double weight = list
                .stream()
                .mapToDouble(x -> cfg.eventWeight(x.eventType()))
                .max()
                .orElse(0);
            Instant lastAt = list.stream().map(UserEventRow::createdAt).max(Comparator.naturalOrder()).orElse(Instant.EPOCH);
            items.add(new HistoryItem(auctionId, weight, lastAt));
        });
        items.sort(Comparator.comparing(HistoryItem::lastAt).reversed().thenComparing(HistoryItem::auctionId, Comparator.reverseOrder()));
        return items.size() > cfg.maxHistory() ? List.copyOf(items.subList(0, cfg.maxHistory())) : items;
    }

    Profile profileFromHistory(List<HistoryItem> history, PersonalConfig cfg) {
        Map<Long, Auction> auctions = auctionRepository
            .findAllById(history.stream().map(HistoryItem::auctionId).toList())
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        Map<Long, Product> products = productsOf(auctions.values());
        Map<Long, Double> prices = cfg.weightPrice() > 0 ? currentPrices(auctions.values()) : Map.of();
        List<double[]> pricePoints = new ArrayList<>();

        float[] sum = null;
        Map<Long, Double> categoryPref = new HashMap<>();
        Map<String, Double> brandPref = new HashMap<>();
        double total = 0;
        for (int k = 0; k < history.size(); k++) {
            HistoryItem item = history.get(k);
            Auction auction = auctions.get(item.auctionId());
            Product product = auction == null ? null : products.get(auction.getProductId());
            if (product == null) {
                continue;
            }
            double coef = item.weight() * Math.pow(0.5, k / cfg.halfLife());
            total += coef;
            Double price = prices.get(auction.getId());
            if (price != null) {
                pricePoints.add(new double[] { coef, Math.log(price) });
            }
            if (product.getCategoryId() != null) {
                categoryPref.merge(product.getCategoryId(), coef, Double::sum);
            }
            String brand = SimilarAuctionService.normalizeBrand(ProductInfoFormat.parse(product.getProductInformation()).brand());
            if (brand != null) {
                brandPref.merge(brand, coef, Double::sum);
            }
            float[] vec = vectorCache.vectorOf(product.getId());
            if (vec == null) {
                continue;
            }
            if (sum == null) {
                sum = new float[vec.length];
            }
            if (vec.length != sum.length) {
                continue;
            }
            for (int i = 0; i < vec.length; i++) {
                sum[i] += (float) (coef * vec[i]);
            }
        }
        float[] p = normalize(sum);
        if (p == null || total <= 0) {
            return null;
        }
        final double t = total;
        categoryPref.replaceAll((key, v) -> v / t);
        brandPref.replaceAll((key, v) -> v / t);
        double[] range = priceRange(pricePoints, cfg);
        return new Profile(SOURCE_HISTORY, p, categoryPref, brandPref, range == null ? null : range[0], range == null ? null : range[1]);
    }

    /** [μ, σ] có trọng số của ln(giá); null nếu ít hơn {@code personal.price.min_items} điểm. */
    static double[] priceRange(List<double[]> points, PersonalConfig cfg) {
        if (points.size() < cfg.priceMinItems()) {
            return null;
        }
        double w = 0;
        double mean = 0;
        for (double[] pt : points) {
            w += pt[0];
            mean += pt[0] * pt[1];
        }
        if (w <= 0) {
            return null;
        }
        mean /= w;
        double var = 0;
        for (double[] pt : points) {
            var += pt[0] * (pt[1] - mean) * (pt[1] - mean);
        }
        double sigma = Math.max(Math.sqrt(var / w), cfg.priceMinSigma());
        return new double[] { mean, sigma };
    }

    /** exp(−z²/2), z = (ln giá − μ) / σ; 0 nếu thiếu tầm giá hoặc giá. */
    static double priceFit(Double price, Double mu, Double sigma) {
        if (price == null || price <= 0 || mu == null || sigma == null || sigma <= 0) {
            return 0;
        }
        double z = (Math.log(price) - mu) / sigma;
        return Math.exp(-0.5 * z * z);
    }

    /** Giá hiện tại (VNĐ) của từng phiên: bid hợp lệ cao nhất, chưa có bid thì giá khởi điểm; bỏ giá ≤ 0. */
    Map<Long, Double> currentPrices(java.util.Collection<Auction> auctions) {
        List<Long> ids = auctions.stream().map(Auction::getId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, BigDecimal> maxBid = new HashMap<>();
        for (BidRepository.AuctionBidStatsProjection s : bidRepository.findBidStatsByAuctionIdsAndValidityStatus(ids, BID_VALID)) {
            if (s.getAuctionId() != null && s.getMaxBidAmount() != null) {
                maxBid.put(s.getAuctionId(), s.getMaxBidAmount());
            }
        }
        Map<Long, Double> result = new HashMap<>();
        for (Auction a : auctions) {
            BigDecimal price = maxBid.getOrDefault(a.getId(), a.getStartingPrice());
            if (price != null && price.signum() > 0) {
                result.put(a.getId(), price.doubleValue());
            }
        }
        return result;
    }

    Profile profileFromInterests(User user) {
        InterestsDTO interests = InterestsCodec.decode(user.getInterests());
        if (!InterestsDTO.STATUS_DONE.equals(interests.getStatus())) {
            return null;
        }
        UserInterestEmbedding embedding = interestEmbeddingRepository.findById(user.getId()).orElse(null);
        if (embedding == null || embedding.getEmbedding() == null || embedding.getEmbedding().length == 0) {
            return null;
        }
        String productModel = vectorCache.model();
        if (productModel != null && !productModel.equals(embedding.getModel())) {
            return null;
        }
        float[] p = normalize(embedding.getEmbedding().clone());
        if (p == null) {
            return null;
        }
        Map<Long, Double> categoryPref = new HashMap<>();
        List<Long> ids = interests.getCategoryIds();
        for (Long id : ids) {
            categoryPref.put(id, 1.0 / ids.size());
        }
        return new Profile(SOURCE_INTERESTS, p, categoryPref, Map.of(), null, null);
    }

    // ------------------------------------------------------------------ Chấm điểm

    /** Phiên ACTIVE chưa hết giờ kèm sản phẩm (một truy vấn phiên + một truy vấn sản phẩm). */
    ActivePool activePool() {
        Instant now = clock.instant();
        Specification<Auction> spec = (root, query, cb) ->
            cb.and(cb.equal(root.get("status"), "ACTIVE"), cb.greaterThan(root.get("endAt"), now));
        List<Auction> auctions = auctionRepository.findAll(spec);
        return new ActivePool(auctions, productsOf(auctions));
    }

    List<Map<String, Object>> rankCandidates(Profile profile, PersonalConfig cfg, Set<Long> excluded, int size, ActivePool pool) {
        List<Auction> candidates = pool
            .auctions()
            .stream()
            .filter(a -> !excluded.contains(a.getId()))
            .toList();
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<Long, Product> products = pool.products();
        boolean usePrice = cfg.weightPrice() > 0 && profile.priceMu() != null && profile.priceSigma() != null;
        Map<Long, Double> prices = usePrice ? currentPrices(candidates) : Map.of();
        Map<Long, Double> scores = new HashMap<>();
        Map<Long, float[]> vectors = new HashMap<>();
        List<Auction> scored = new ArrayList<>();
        for (Auction a : candidates) {
            Product p = products.get(a.getProductId());
            float[] vec = p == null ? null : vectorCache.vectorOf(p.getId());
            if (vec == null || vec.length != profile.vector().length) {
                continue;
            }
            double score = ProductVectorCache.dot(profile.vector(), vec);
            if (p.getCategoryId() != null) {
                score += cfg.weightCategory() * profile.categoryPref().getOrDefault(p.getCategoryId(), 0d);
            }
            String brand = SimilarAuctionService.normalizeBrand(ProductInfoFormat.parse(p.getProductInformation()).brand());
            if (brand != null) {
                score += cfg.weightBrand() * profile.brandPref().getOrDefault(brand, 0d);
            }
            if (usePrice) {
                score += cfg.weightPrice() * priceFit(prices.get(a.getId()), profile.priceMu(), profile.priceSigma());
            }
            scores.put(a.getId(), score);
            vectors.put(a.getId(), vec);
            scored.add(a);
        }
        scored.sort(
            Comparator.comparingDouble((Auction a) -> scores.get(a.getId()))
                .reversed()
                .thenComparing(Auction::getId, Comparator.naturalOrder())
        );
        int poolSize = Math.max(cfg.diversityPoolSize(), size);
        List<Auction> mmrPool = scored.size() > poolSize ? scored.subList(0, poolSize) : scored;
        List<Auction> top = MmrReranker.rerank(
            mmrPool,
            a -> scores.get(a.getId()),
            a -> vectors.get(a.getId()),
            size,
            cfg.diversityLambda()
        );
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> raw : publicAuctionService.buildAuctionCards(top)) {
            Map<String, Object> card = new LinkedHashMap<>(raw);
            card.put("score", Math.round(scores.getOrDefault((Long) raw.get("auctionId"), 0d) * 10000d) / 10000d);
            result.add(card);
        }
        return result;
    }

    /** Bù bằng "Phiên hot" (toàn sàn), bỏ phiên đã có và phiên bị loại. {@code score} = null. */
    List<Map<String, Object>> popularFill(List<Map<String, Object>> already, Set<Long> excluded, int need) {
        if (need <= 0) {
            return List.of();
        }
        Set<Object> taken = new HashSet<>();
        already.forEach(c -> taken.add(c.get("auctionId")));
        int fetch = Math.min(PersonalConfigService.MAX_TOP_SIZE, need + excluded.size() + taken.size());
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> raw : popularityService.getHotAuctions(null, fetch)) {
            Object id = raw.get("auctionId");
            if (taken.contains(id) || (id instanceof Long l && excluded.contains(l))) {
                continue;
            }
            Map<String, Object> card = new LinkedHashMap<>(raw);
            card.put("score", null);
            result.add(card);
            taken.add(id);
            if (result.size() >= need) {
                break;
            }
        }
        return result;
    }

    private Map<Long, Product> productsOf(java.util.Collection<Auction> auctions) {
        List<Long> ids = auctions.stream().map(Auction::getProductId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return productRepository.findAllById(ids).stream().collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    static float[] normalize(float[] v) {
        if (v == null) {
            return null;
        }
        double norm = 0;
        for (float x : v) {
            norm += (double) x * x;
        }
        if (norm <= 0) {
            return null;
        }
        double inv = 1 / Math.sqrt(norm);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = (float) (v[i] * inv);
        }
        return out;
    }
}
