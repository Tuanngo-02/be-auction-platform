package com.auction.system.service;

import com.auction.system.repository.CategoryAffinityRepository;
import com.auction.system.repository.CategoryAffinityRepository.CategoryPair;
import com.auction.system.service.CategoryAffinityConfigService.CategoryAffinityConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Liên kết danh mục ("người quan tâm Đồng hồ cũng xem Máy ảnh") và điểm khám phá cho "Dành cho bạn".
 *
 * <pre>
 * Liên kết: sim(c1, c2) Jaccard (xem {@link CategoryAffinityRepository}); giữ cặp có sim ≥ min_similarity, mỗi danh mục tối đa top_related.
 * điểm_khám_phá(e) = Σ_c categoryPref(c) × sim(c, e)      bỏ e có categoryPref(e) ≥ liked_threshold
 * </pre>
 *
 * Kết quả giữ trong RAM và Redis {@code cf:category:related} (TTL 2 giờ); job nền tính lại mỗi
 * {@code application.cf.category-refresh-ms} (mặc định 1 giờ) vì liên kết danh mục thay đổi chậm.
 */
@Service
@Transactional(readOnly = true)
public class CategoryAffinityService {

    public static final String CACHE_KEY = "cf:category:related";
    public static final Duration CACHE_TTL = Duration.ofHours(2);

    private static final Logger LOG = LoggerFactory.getLogger(CategoryAffinityService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Danh mục liên quan của một danh mục. */
    public record RelatedCategory(Long categoryId, String categoryName, double score, long coUsers) {}

    /** Danh mục nên khám phá, kèm danh mục gốc đóng góp nhiều nhất (để ghi "vì bạn quan tâm ..."). */
    public record ExploreCategory(Long categoryId, String categoryName, double score, Long fromCategoryId, String fromCategoryName) {}

    /**
     * Bảng liên kết đã tính.
     *
     * @param pairs mọi cặp có C ≥ min_co_users (cả hai chiều), để admin xem
     * @param related danh mục → danh sách liên quan đã lọc theo min_similarity và top_related
     */
    public record Snapshot(
        long refreshedAtMillis,
        Map<Long, String> names,
        List<CategoryPair> pairs,
        Map<Long, List<RelatedCategory>> related
    ) {
        static Snapshot empty() {
            return new Snapshot(0, Map.of(), List.of(), Map.of());
        }
    }

    private final CategoryAffinityRepository repository;
    private final CategoryAffinityConfigService configService;
    private final RedissonClient redissonClient;
    private Clock clock = Clock.systemUTC();
    private volatile Snapshot snapshot;

    public CategoryAffinityService(
        CategoryAffinityRepository repository,
        CategoryAffinityConfigService configService,
        RedissonClient redissonClient
    ) {
        this.repository = repository;
        this.configService = configService;
        this.redissonClient = redissonClient;
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    // ------------------------------------------------------------------ Job nền

    /** Tính lại bảng liên kết, ghi RAM và Redis. Trả về tóm tắt (để API admin hiển thị). */
    @Scheduled(
        fixedDelayString = "${application.cf.category-refresh-ms:3600000}",
        initialDelayString = "${application.cf.category-refresh-ms:3600000}"
    )
    public Map<String, Object> refresh() {
        Instant now = clock.instant();
        long started = System.currentTimeMillis();
        Map<String, Object> summary = new LinkedHashMap<>();
        try {
            Snapshot computed = compute(configService.getConfig(), now);
            snapshot = computed;
            writeCache(computed);
            long tookMs = System.currentTimeMillis() - started;
            LOG.info(
                "Liên kết danh mục: {} cặp, {} danh mục có liên quan, {} ms",
                computed.pairs().size(),
                computed.related().size(),
                tookMs
            );
            summary.put("pairCount", computed.pairs().size());
            summary.put("categoriesWithRelated", computed.related().size());
            summary.put("tookMs", tookMs);
        } catch (RuntimeException e) {
            // Job nền không được làm sập scheduler; lần sau sẽ thử lại.
            LOG.warn("Không tính lại được liên kết danh mục: {}", e.getMessage());
            summary.put("error", e.getMessage());
        }
        summary.put("refreshedAt", now);
        return summary;
    }

    /** Xóa RAM và Redis (test / khi cần tính lại từ đầu). */
    public void clear() {
        snapshot = null;
        try {
            redissonClient.getBucket(CACHE_KEY, StringCodec.INSTANCE).delete();
        } catch (RuntimeException e) {
            LOG.warn("Không xóa được cache {}: {}", CACHE_KEY, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Đọc

    /** Bảng liên kết hiện tại: RAM → Redis → tính mới. */
    public Snapshot current() {
        Snapshot s = snapshot;
        if (s != null) {
            return s;
        }
        s = readCache();
        if (s == null) {
            try {
                s = compute(configService.getConfig(), clock.instant());
                writeCache(s);
            } catch (RuntimeException e) {
                LOG.warn("Không tính được liên kết danh mục: {}", e.getMessage());
                return Snapshot.empty();
            }
        }
        snapshot = s;
        return s;
    }

    /** Danh mục liên quan của một danh mục (rỗng nếu chưa đủ dữ liệu). */
    public List<RelatedCategory> relatedOf(Long categoryId) {
        return current().related().getOrDefault(categoryId, List.of());
    }

    public List<ExploreCategory> exploreCategories(Map<Long, Double> categoryPref) {
        return exploreCategories(categoryPref, configService.getConfig());
    }

    /**
     * điểm_khám_phá(e) = Σ_c categoryPref(c) × sim(c, e); bỏ danh mục người dùng đã thích (pref ≥ liked_threshold).
     * Sắp giảm dần theo điểm (hòa thì theo id).
     */
    public List<ExploreCategory> exploreCategories(Map<Long, Double> categoryPref, CategoryAffinityConfig cfg) {
        if (categoryPref == null || categoryPref.isEmpty()) {
            return List.of();
        }
        Snapshot s = current();
        Map<Long, Double> score = new HashMap<>();
        Map<Long, Long> bestFrom = new HashMap<>();
        Map<Long, Double> bestContribution = new HashMap<>();
        categoryPref.forEach((c, pref) -> {
            if (pref == null || pref <= 0) {
                return;
            }
            for (RelatedCategory r : s.related().getOrDefault(c, List.of())) {
                Long e = r.categoryId();
                if (categoryPref.getOrDefault(e, 0d) >= cfg.likedThreshold()) {
                    continue;
                }
                double contribution = pref * r.score();
                score.merge(e, contribution, Double::sum);
                if (contribution > bestContribution.getOrDefault(e, -1d)) {
                    bestContribution.put(e, contribution);
                    bestFrom.put(e, c);
                }
            }
        });
        List<ExploreCategory> result = new ArrayList<>();
        score.forEach((e, v) -> {
            Long from = bestFrom.get(e);
            result.add(new ExploreCategory(e, s.names().get(e), round(v), from, s.names().get(from)));
        });
        result.sort(Comparator.comparingDouble(ExploreCategory::score).reversed().thenComparing(ExploreCategory::categoryId));
        return result;
    }

    // ------------------------------------------------------------------ Nội bộ

    Snapshot compute(CategoryAffinityConfig cfg, Instant now) {
        List<CategoryPair> pairs = repository.findPairs(now.minus(Duration.ofDays(cfg.lookbackDays())), cfg.minCoUsers());
        Map<Long, String> names = repository.findCategoryNames();
        return new Snapshot(now.toEpochMilli(), names, pairs, buildRelated(pairs, names, cfg));
    }

    /** Lọc sim ≥ min_similarity, sắp theo sim (hòa thì theo số người chung), giữ top_related cho mỗi danh mục. */
    static Map<Long, List<RelatedCategory>> buildRelated(List<CategoryPair> pairs, Map<Long, String> names, CategoryAffinityConfig cfg) {
        Map<Long, List<CategoryPair>> byCategory = new LinkedHashMap<>();
        for (CategoryPair p : pairs) {
            if (p.sim() >= cfg.minSimilarity() && p.coUsers() >= cfg.minCoUsers()) {
                byCategory.computeIfAbsent(p.categoryA(), k -> new ArrayList<>()).add(p);
            }
        }
        Map<Long, List<RelatedCategory>> related = new LinkedHashMap<>();
        byCategory.forEach((a, list) ->
            related.put(
                a,
                list
                    .stream()
                    .sorted(
                        Comparator.comparingDouble(CategoryPair::sim)
                            .reversed()
                            .thenComparing(Comparator.comparingLong(CategoryPair::coUsers).reversed())
                            .thenComparing(CategoryPair::categoryB)
                    )
                    .limit(cfg.topRelated())
                    .map(p -> new RelatedCategory(p.categoryB(), names.get(p.categoryB()), round(p.sim()), p.coUsers()))
                    .toList()
            )
        );
        return related;
    }

    private static double round(double v) {
        return Math.round(v * 10000d) / 10000d;
    }

    private void writeCache(Snapshot s) {
        try {
            RBucket<String> bucket = redissonClient.getBucket(CACHE_KEY, StringCodec.INSTANCE);
            bucket.set(MAPPER.writeValueAsString(s), CACHE_TTL);
        } catch (JsonProcessingException | RuntimeException e) {
            LOG.warn("Không ghi được cache {}: {}", CACHE_KEY, e.getMessage());
        }
    }

    private Snapshot readCache() {
        try {
            RBucket<String> bucket = redissonClient.getBucket(CACHE_KEY, StringCodec.INSTANCE);
            String raw = bucket.get();
            return raw == null ? null : MAPPER.readValue(raw, Snapshot.class);
        } catch (JsonProcessingException | RuntimeException e) {
            LOG.warn("Không đọc được cache {}: {}", CACHE_KEY, e.getMessage());
            return null;
        }
    }
}
