package com.auction.system.service;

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Phiên tương tự" theo nội dung sản phẩm.
 *
 * <pre>
 * score = dot(vec_q, vec_c) + wCat × cùng_danh_mục + wBrand × cùng_thương_hiệu
 * </pre>
 *
 * <ul>
 *   <li>Vector đã chuẩn hóa L2 nên tích vô hướng = cosine. Toàn bộ vector giữ trong RAM, nạp lại sau mỗi lần đồng bộ.</li>
 *   <li>Ứng viên: phiên ACTIVE chưa hết giờ, trừ chính phiên đang xem (và phiên khác của cùng sản phẩm).</li>
 *   <li>Thương hiệu so theo chữ thường, bỏ khoảng trắng; không tính khi rỗng.</li>
 *   <li>Dự phòng (ai-recommend tắt hoặc phiên chưa có vector): phiên ACTIVE cùng danh mục xếp theo hot_score của Popularity.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class SimilarAuctionService {

    public static final String MODE_CONTENT = "CONTENT";
    public static final String MODE_FALLBACK = "FALLBACK";

    private static final Logger LOG = LoggerFactory.getLogger(SimilarAuctionService.class);

    /** Một kết quả đã xếp hạng (trước khi dựng thẻ). */
    public record ScoredAuction(Auction auction, double score) {}

    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final ProductEmbeddingRepository embeddingRepository;
    private final ContentConfigService contentConfigService;
    private final PopularityRepository popularityRepository;
    private final PopularityConfigService popularityConfigService;
    private final PublicAuctionService publicAuctionService;
    private final ApplicationProperties.AiRecommend props;
    private Clock clock = Clock.systemUTC();

    private volatile Map<Long, float[]> vectors = Map.of();
    private volatile boolean loaded;

    public SimilarAuctionService(
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        ProductEmbeddingRepository embeddingRepository,
        ContentConfigService contentConfigService,
        PopularityRepository popularityRepository,
        PopularityConfigService popularityConfigService,
        PublicAuctionService publicAuctionService,
        ApplicationProperties applicationProperties
    ) {
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.embeddingRepository = embeddingRepository;
        this.contentConfigService = contentConfigService;
        this.popularityRepository = popularityRepository;
        this.popularityConfigService = popularityConfigService;
        this.publicAuctionService = publicAuctionService;
        this.props = applicationProperties.getAiRecommend();
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    // ------------------------------------------------------------------ Bộ nhớ đệm vector

    /** Nạp lại toàn bộ vector từ DB (gọi sau mỗi lần đồng bộ). Chỉ giữ vector của mô hình được cập nhật gần nhất. */
    public void reload() {
        List<ProductEmbedding> rows = embeddingRepository.findAll();
        String model = rows
            .stream()
            .filter(e -> e.getUpdatedAt() != null)
            .max(Comparator.comparing(ProductEmbedding::getUpdatedAt))
            .map(ProductEmbedding::getModel)
            .orElse(null);
        Map<Long, float[]> next = new HashMap<>();
        for (ProductEmbedding e : rows) {
            if (Objects.equals(model, e.getModel()) && e.getEmbedding() != null && e.getEmbedding().length > 0) {
                next.put(e.getProductId(), e.getEmbedding());
            }
        }
        this.vectors = Collections.unmodifiableMap(next);
        this.loaded = true;
        LOG.info("Loaded {} product vectors (model={})", next.size(), model);
    }

    public int cachedVectorCount() {
        return vectors.size();
    }

    // ------------------------------------------------------------------ Phiên tương tự

    /**
     * Thẻ phiên (giống GET /api/auctions) kèm {@code score} và {@code similarityMode} (CONTENT / FALLBACK).
     *
     * @param limit null = {@code content.top_size}; giới hạn trong [1, 50]
     */
    public List<Map<String, Object>> getSimilar(Long auctionId, Integer limit) {
        Auction source = auctionRepository
            .findById(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        ContentConfig cfg = contentConfigService.getConfig();
        int size = Math.clamp(limit == null ? cfg.topSize() : limit, 1, ContentConfigService.MAX_TOP_SIZE);
        Product sourceProduct = productRepository.findById(source.getProductId()).orElse(null);

        String mode = MODE_CONTENT;
        List<ScoredAuction> ranked = List.of();
        if (props.isEnabled() && sourceProduct != null) {
            ranked = rankByContent(source, sourceProduct, cfg, size);
        }
        if (ranked.isEmpty()) {
            mode = MODE_FALLBACK;
            ranked = rankFallback(source, sourceProduct, size);
        }

        List<Map<String, Object>> cards = publicAuctionService.buildAuctionCards(ranked.stream().map(ScoredAuction::auction).toList());
        Map<Long, Double> scoreById = new HashMap<>();
        ranked.forEach(s -> scoreById.put(s.auction().getId(), s.score()));
        List<Map<String, Object>> result = new ArrayList<>(cards.size());
        for (Map<String, Object> raw : cards) {
            Map<String, Object> card = new LinkedHashMap<>(raw);
            double score = scoreById.getOrDefault((Long) raw.get("auctionId"), 0d);
            card.put("score", Math.round(score * 10000d) / 10000d);
            card.put("similarityMode", mode);
            result.add(card);
        }
        return result;
    }

    /** Xếp hạng theo vector; trả rỗng nếu phiên nguồn chưa có vector. */
    List<ScoredAuction> rankByContent(Auction source, Product sourceProduct, ContentConfig cfg, int size) {
        if (!loaded) {
            reload();
        }
        Map<Long, float[]> cache = vectors;
        float[] query = cache.get(sourceProduct.getId());
        if (query == null) {
            return List.of();
        }
        List<Auction> candidates = activeCandidates(source);
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<Long, Product> products = productRepository
            .findAllById(candidates.stream().map(Auction::getProductId).distinct().toList())
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));
        String sourceBrand = normalizeBrand(ProductInfoFormat.parse(sourceProduct.getProductInformation()).brand());

        List<ScoredAuction> scored = new ArrayList<>();
        for (Auction candidate : candidates) {
            Product p = products.get(candidate.getProductId());
            float[] vec = cache.get(candidate.getProductId());
            if (p == null || vec == null || vec.length != query.length) {
                continue;
            }
            double score = dot(query, vec);
            if (sourceProduct.getCategoryId() != null && sourceProduct.getCategoryId().equals(p.getCategoryId())) {
                score += cfg.weightCategory();
            }
            String brand = normalizeBrand(ProductInfoFormat.parse(p.getProductInformation()).brand());
            if (sourceBrand != null && sourceBrand.equals(brand)) {
                score += cfg.weightBrand();
            }
            scored.add(new ScoredAuction(candidate, score));
        }
        scored.sort(
            Comparator.comparingDouble(ScoredAuction::score)
                .reversed()
                .thenComparing(s -> s.auction().getId(), Comparator.naturalOrder())
        );
        return scored.size() > size ? List.copyOf(scored.subList(0, size)) : scored;
    }

    /** Dự phòng: phiên ACTIVE cùng danh mục theo hot_score (Popularity). */
    List<ScoredAuction> rankFallback(Auction source, Product sourceProduct, int size) {
        if (sourceProduct == null || sourceProduct.getCategoryId() == null) {
            return List.of();
        }
        PopularityConfig pc = popularityConfigService.getConfig();
        List<HotAuctionScore> hot = popularityRepository.findHotAuctions(
            clock.instant(),
            pc.weightBidder(),
            pc.weightPrice(),
            pc.weightTime(),
            sourceProduct.getCategoryId(),
            size + 1
        );
        List<Long> ids = hot
            .stream()
            .map(HotAuctionScore::auctionId)
            .filter(id -> !id.equals(source.getId()))
            .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Auction> byId = auctionRepository
            .findAllById(ids)
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        List<ScoredAuction> result = new ArrayList<>();
        for (HotAuctionScore h : hot) {
            Auction a = byId.get(h.auctionId());
            if (a == null || a.getId().equals(source.getId()) || Objects.equals(a.getProductId(), source.getProductId())) {
                continue;
            }
            result.add(new ScoredAuction(a, h.hotScore()));
            if (result.size() >= size) {
                break;
            }
        }
        return result;
    }

    private List<Auction> activeCandidates(Auction source) {
        Instant now = clock.instant();
        Specification<Auction> spec = (root, query, cb) ->
            cb.and(
                cb.equal(root.get("status"), "ACTIVE"),
                cb.greaterThan(root.get("endAt"), now),
                cb.notEqual(root.get("id"), source.getId()),
                cb.notEqual(root.get("productId"), source.getProductId())
            );
        return auctionRepository.findAll(spec);
    }

    static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += (double) a[i] * b[i];
        }
        return sum;
    }

    /** Chữ thường, bỏ mọi khoảng trắng; rỗng → null (không tính trùng thương hiệu). */
    static String normalizeBrand(String brand) {
        if (StringUtils.isBlank(brand)) {
            return null;
        }
        return StringUtils.deleteWhitespace(brand).toLowerCase(Locale.ROOT);
    }
}
