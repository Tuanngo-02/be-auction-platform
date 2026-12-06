package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.PopularityRepository;
import com.auction.system.repository.PopularityRepository.HotAuctionScore;
import com.auction.system.service.PopularityConfigService.PopularityConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Phiên hot": xếp hạng phiên ACTIVE theo hot_score (xem {@link PopularityRepository}), lưu danh sách id vào Redis.
 *
 * <ul>
 *   <li>Job nền tính lại danh sách toàn sàn và từng danh mục mỗi {@code application.popularity.refresh-ms} (mặc định 5 phút).</li>
 *   <li>Key Redis: {@code popularity:hot:global}, {@code popularity:hot:category:{id}}; TTL 10 phút. Giá trị dạng
 *       {@code "auctionId:score,auctionId:score"}.</li>
 *   <li>Khi đọc: cache trống thì tính trực tiếp rồi ghi cache; luôn loại phiên đã hết giờ hoặc không còn ACTIVE.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class PopularityService {

    public static final String KEY_GLOBAL = "popularity:hot:global";
    public static final String KEY_CATEGORY_PREFIX = "popularity:hot:category:";
    public static final Duration CACHE_TTL = Duration.ofMinutes(10);

    private static final Logger LOG = LoggerFactory.getLogger(PopularityService.class);
    /** Thời gian giữ trong RAM tập danh mục đang có phiên ACTIVE (chặn tạo key Redis cho danh mục không tồn tại). */
    static final Duration ACTIVE_CATEGORIES_TTL = Duration.ofSeconds(60);

    /** Một mục trong danh sách đã xếp hạng. */
    public record RankedEntry(Long auctionId, double hotScore) {}

    private final PopularityRepository popularityRepository;
    private final PopularityConfigService configService;
    private final AuctionRepository auctionRepository;
    private final PublicAuctionService publicAuctionService;
    private final RedissonClient redissonClient;
    private Clock clock = Clock.systemUTC();
    private volatile Set<Long> activeCategoryIds;
    private volatile Instant activeCategoriesLoadedAt = Instant.EPOCH;

    public PopularityService(
        PopularityRepository popularityRepository,
        PopularityConfigService configService,
        AuctionRepository auctionRepository,
        PublicAuctionService publicAuctionService,
        RedissonClient redissonClient
    ) {
        this.popularityRepository = popularityRepository;
        this.configService = configService;
        this.auctionRepository = auctionRepository;
        this.publicAuctionService = publicAuctionService;
        this.redissonClient = redissonClient;
    }

    /** Cho phép test cố định thời gian. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    // ------------------------------------------------------------------ Job nền

    /** Tính lại toàn bộ danh sách và ghi cache. Trả về số danh sách đã ghi (để API admin hiển thị). */
    @Scheduled(
        fixedDelayString = "${application.popularity.refresh-ms:300000}",
        initialDelayString = "${application.popularity.refresh-ms:300000}"
    )
    public Map<String, Object> refreshHotAuctions() {
        Instant now = clock.instant();
        PopularityConfig cfg = configService.getConfig();
        Map<String, Object> summary = new LinkedHashMap<>();
        try {
            List<RankedEntry> global = compute(null, cfg, now);
            writeCache(KEY_GLOBAL, global);
            List<Long> categoryIds = popularityRepository.findActiveCategoryIds(now);
            rememberActiveCategories(categoryIds, now);
            for (Long categoryId : categoryIds) {
                writeCache(cacheKey(categoryId), compute(categoryId, cfg, now));
            }
            summary.put("globalSize", global.size());
            summary.put("categoryCount", categoryIds.size());
        } catch (RuntimeException e) {
            // Job nền không được làm sập scheduler; lần sau sẽ thử lại.
            LOG.warn("Không tính lại được danh sách phiên hot: {}", e.getMessage());
            summary.put("error", e.getMessage());
        }
        summary.put("refreshedAt", now);
        return summary;
    }

    // ------------------------------------------------------------------ Đọc danh sách

    /** Tập danh mục đang có phiên ACTIVE; giữ trong RAM {@link #ACTIVE_CATEGORIES_TTL}, job nền cũng làm mới. */
    private Set<Long> activeCategoryIds(Instant now) {
        Set<Long> ids = activeCategoryIds;
        if (ids == null || !now.isBefore(activeCategoriesLoadedAt.plus(ACTIVE_CATEGORIES_TTL))) {
            ids = rememberActiveCategories(popularityRepository.findActiveCategoryIds(now), now);
        }
        return ids;
    }

    /**
     * Danh mục có phiên ACTIVE không. Nếu không có trong tập đang nhớ thì nạp lại một lần (truy vấn nhẹ) để danh mục
     * vừa có phiên mở không bị trả rỗng tới 60 giây; id không tồn tại chỉ tốn truy vấn này, không tính điểm, không tạo key.
     */
    private boolean isActiveCategory(Long categoryId, Instant now) {
        if (activeCategoryIds(now).contains(categoryId)) {
            return true;
        }
        return rememberActiveCategories(popularityRepository.findActiveCategoryIds(now), now).contains(categoryId);
    }

    private Set<Long> rememberActiveCategories(List<Long> categoryIds, Instant now) {
        Set<Long> ids = Set.copyOf(categoryIds);
        activeCategoryIds = ids;
        activeCategoriesLoadedAt = now;
        return ids;
    }

    /**
     * Danh sách thẻ phiên hot (cùng định dạng thẻ với GET /api/auctions) kèm {@code rank} (1 = hot nhất) và {@code hotScore}.
     *
     * @param categoryId null = toàn sàn
     * @param limit null = dùng {@code popularity.top_size}; luôn bị giới hạn trong [1, 50]
     */
    public List<Map<String, Object>> getHotAuctions(Long categoryId, Integer limit) {
        PopularityConfig cfg = configService.getConfig();
        int size = Math.clamp(limit == null ? cfg.topSize() : limit, 1, PopularityConfigService.MAX_TOP_SIZE);
        Instant now = clock.instant();

        String key = cacheKey(categoryId);
        List<RankedEntry> ranked = readCache(key);
        if (ranked == null) {
            // Danh mục không tồn tại / không còn phiên ACTIVE: trả rỗng, không tính và không tạo key Redis cho id tùy ý.
            if (categoryId != null && !isActiveCategory(categoryId, now)) {
                return List.of();
            }
            ranked = compute(categoryId, cfg, now);
            writeCache(key, ranked);
        }
        if (ranked.isEmpty()) {
            return List.of();
        }

        Map<Long, Auction> auctionsById = auctionRepository
            .findAllById(ranked.stream().map(RankedEntry::auctionId).toList())
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));

        List<Auction> auctions = new ArrayList<>();
        List<RankedEntry> kept = new ArrayList<>();
        for (RankedEntry entry : ranked) {
            Auction a = auctionsById.get(entry.auctionId());
            if (a == null || !"ACTIVE".equals(a.getStatus()) || a.getEndAt() == null || !a.getEndAt().isAfter(now)) {
                continue;
            }
            auctions.add(a);
            kept.add(entry);
            if (auctions.size() >= size) {
                break;
            }
        }

        List<Map<String, Object>> cards = publicAuctionService.buildAuctionCards(auctions);
        List<Map<String, Object>> result = new ArrayList<>(cards.size());
        for (int i = 0; i < cards.size(); i++) {
            Map<String, Object> card = new LinkedHashMap<>(cards.get(i));
            card.put("rank", i + 1);
            card.put("hotScore", kept.get(i).hotScore());
            result.add(card);
        }
        return result;
    }

    /** Xóa cache để lần đọc kế tiếp tính lại (dùng khi admin đổi trọng số). */
    public void evictAll() {
        redissonClient.getKeys().deleteByPattern("popularity:hot:*");
    }

    // ------------------------------------------------------------------ Nội bộ

    static String cacheKey(Long categoryId) {
        return categoryId == null ? KEY_GLOBAL : KEY_CATEGORY_PREFIX + categoryId;
    }

    private List<RankedEntry> compute(Long categoryId, PopularityConfig cfg, Instant now) {
        return popularityRepository
            .findHotAuctions(now, cfg.weightBidder(), cfg.weightPrice(), cfg.weightTime(), categoryId, PopularityConfigService.MAX_TOP_SIZE)
            .stream()
            .map(s -> new RankedEntry(s.auctionId(), s.hotScore()))
            .toList();
    }

    private void writeCache(String key, List<RankedEntry> entries) {
        String value = entries
            .stream()
            .map(e -> e.auctionId() + ":" + e.hotScore())
            .collect(Collectors.joining(","));
        try {
            RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
            bucket.set(value, CACHE_TTL);
        } catch (RuntimeException e) {
            LOG.warn("Không ghi được cache {}: {}", key, e.getMessage());
        }
    }

    /** null = chưa có cache (hoặc Redis lỗi); danh sách rỗng = đã tính và không có phiên nào. */
    private List<RankedEntry> readCache(String key) {
        String raw;
        try {
            RBucket<String> bucket = redissonClient.getBucket(key, StringCodec.INSTANCE);
            raw = bucket.get();
        } catch (RuntimeException e) {
            LOG.warn("Không đọc được cache {}: {}", key, e.getMessage());
            return null;
        }
        if (raw == null) {
            return null;
        }
        List<RankedEntry> entries = new ArrayList<>();
        for (String part : StringUtils.split(raw, ',')) {
            String[] kv = part.split(":", 2);
            try {
                entries.add(new RankedEntry(Long.valueOf(kv[0]), kv.length > 1 ? Double.parseDouble(kv[1]) : 0));
            } catch (NumberFormatException e) {
                LOG.warn("Bỏ qua mục cache lỗi '{}' trong {}", part, key);
            }
        }
        return entries;
    }
}
