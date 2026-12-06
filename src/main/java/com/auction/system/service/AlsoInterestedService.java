package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.CoOccurrenceRepository;
import com.auction.system.repository.CoOccurrenceRepository.CoOccurrence;
import com.auction.system.service.CfConfigService.CfConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Người xem phiên này cũng quan tâm": CF item-based, độ tương đồng Jaccard giữa các phiên (xem {@link CoOccurrenceRepository}).
 *
 * <ul>
 *   <li>Job nền tính lại cho mọi phiên mỗi {@code application.cf.refresh-ms} (mặc định 15 phút).</li>
 *   <li>Key Redis {@code cf:also:{auctionId}}, TTL 30 phút, giá trị {@code {"n": n(A), "items": [{"auctionId", "score"}]}}.</li>
 *   <li>Khi đọc: cache trống thì tính riêng cho phiên đó rồi ghi cache; luôn loại phiên đã hết giờ hoặc không còn ACTIVE.</li>
 *   <li>{@code available = false} khi n(A) &lt; cf.min_interactions hoặc còn ít hơn cf.min_items_to_show phiên; FE ẩn mục.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class AlsoInterestedService {

    public static final String KEY_PREFIX = "cf:also:";
    public static final Duration CACHE_TTL = Duration.ofMinutes(30);
    /** Phiên chưa có cặp nào: cache kết quả rỗng ngắn hạn để không chạy lại truy vấn CF mỗi request, nhưng sớm thấy cặp mới. */
    public static final Duration EMPTY_CACHE_TTL = Duration.ofMinutes(5);
    static final String LOCK_PREFIX = "cf:also:lock:";
    /** Thời gian chờ request khác đang tính cùng phiên (single-flight). */
    private static final long LOCK_WAIT_MS = 5_000;
    /** Tự nhả khóa nếu instance đang tính bị treo/chết. */
    private static final long LOCK_LEASE_MS = 30_000;

    private static final Logger LOG = LoggerFactory.getLogger(AlsoInterestedService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Một phiên gợi ý trong cache. */
    public record ScoredItem(Long auctionId, double score) {}

    /** Kết quả đã tính cho một phiên A. */
    public record CachedResult(long n, List<ScoredItem> items) {}

    private final CoOccurrenceRepository coOccurrenceRepository;
    private final CfConfigService configService;
    private final AuctionRepository auctionRepository;
    private final PublicAuctionService publicAuctionService;
    private final RedissonClient redissonClient;
    private Clock clock = Clock.systemUTC();

    public AlsoInterestedService(
        CoOccurrenceRepository coOccurrenceRepository,
        CfConfigService configService,
        AuctionRepository auctionRepository,
        PublicAuctionService publicAuctionService,
        RedissonClient redissonClient
    ) {
        this.coOccurrenceRepository = coOccurrenceRepository;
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

    /** Tính lại cho mọi phiên và ghi cache. Trả về tóm tắt (để API admin hiển thị). */
    @Scheduled(fixedDelayString = "${application.cf.refresh-ms:900000}", initialDelayString = "${application.cf.refresh-ms:900000}")
    public Map<String, Object> refreshAll() {
        Instant now = clock.instant();
        long started = System.currentTimeMillis();
        Map<String, Object> summary = new LinkedHashMap<>();
        try {
            CfConfig cfg = configService.getConfig();
            Map<Long, CachedResult> results = group(query(null, cfg, now), cfg.topSize());
            results.forEach((auctionId, result) -> writeCache(auctionId, result));
            long tookMs = System.currentTimeMillis() - started;
            LOG.info("CF 'cũng quan tâm': đã tính {} phiên trong {} ms", results.size(), tookMs);
            summary.put("auctionCount", results.size());
            summary.put("tookMs", tookMs);
        } catch (RuntimeException e) {
            // Job nền không được làm sập scheduler; lần sau sẽ thử lại.
            LOG.warn("Không tính lại được 'cũng quan tâm': {}", e.getMessage());
            summary.put("error", e.getMessage());
        }
        summary.put("refreshedAt", now);
        return summary;
    }

    // ------------------------------------------------------------------ Đọc

    /**
     * {@code {available, interestedUsers, items}}; items là thẻ phiên (giống GET /api/auctions) kèm {@code score} (Jaccard).
     *
     * @param limit null = dùng {@code cf.top_size}; luôn bị giới hạn trong [1, 50]
     */
    public Map<String, Object> getAlsoInterested(Long auctionId, Integer limit) {
        if (!auctionRepository.existsById(auctionId)) {
            throw new ResourceNotFoundException("Không tìm thấy phiên đấu giá");
        }
        CfConfig cfg = configService.getConfig();
        int size = Math.clamp(limit == null ? cfg.topSize() : limit, 1, CfConfigService.MAX_TOP_SIZE);
        Instant now = clock.instant();

        CachedResult cached = readCache(auctionId);
        if (cached == null) {
            cached = computeOnMiss(auctionId, cfg, now);
        }

        if (cached.n() < cfg.minInteractions() || cached.items().isEmpty()) {
            return response(false, cached.n(), List.of());
        }

        Map<Long, Auction> auctionsById = auctionRepository
            .findAllById(cached.items().stream().map(ScoredItem::auctionId).toList())
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        List<Auction> auctions = new ArrayList<>();
        List<ScoredItem> kept = new ArrayList<>();
        for (ScoredItem item : cached.items()) {
            Auction a = auctionsById.get(item.auctionId());
            if (a == null || !"ACTIVE".equals(a.getStatus()) || a.getEndAt() == null || !a.getEndAt().isAfter(now)) {
                continue;
            }
            auctions.add(a);
            kept.add(item);
        }
        // Ngưỡng hiển thị xét trên số phiên còn hợp lệ, trước khi cắt theo limit.
        if (kept.size() < cfg.minItemsToShow()) {
            return response(false, cached.n(), List.of());
        }
        if (auctions.size() > size) {
            auctions = auctions.subList(0, size);
            kept = kept.subList(0, size);
        }

        List<Map<String, Object>> cards = publicAuctionService.buildAuctionCards(auctions);
        List<Map<String, Object>> items = new ArrayList<>(cards.size());
        for (int i = 0; i < cards.size(); i++) {
            Map<String, Object> card = new LinkedHashMap<>(cards.get(i));
            card.put("score", kept.get(i).score());
            items.add(card);
        }
        return response(true, cached.n(), items);
    }

    /** Xóa cache để lần đọc kế tiếp tính lại (dùng khi admin đổi tham số). */
    public void evictAll() {
        try {
            redissonClient.getKeys().deleteByPattern(KEY_PREFIX + "*");
        } catch (RuntimeException e) {
            LOG.warn("Không xóa được cache 'cũng quan tâm': {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Nội bộ

    static String cacheKey(Long auctionId) {
        return KEY_PREFIX + auctionId;
    }

    /**
     * Cache trống: chỉ một request (trên mọi instance) được tính cho phiên này nhờ khóa Redisson; các request khác chờ rồi đọc
     * lại cache. Hết thời gian chờ mà vẫn chưa có cache thì trả kết quả rỗng (FE ẩn mục), không chạy truy vấn thêm.
     * Redis lỗi khi lấy khóa thì tính trực tiếp như cũ.
     */
    private CachedResult computeOnMiss(Long auctionId, CfConfig cfg, Instant now) {
        RLock lock;
        boolean locked;
        try {
            lock = redissonClient.getLock(LOCK_PREFIX + auctionId);
            locked = lock.tryLock(LOCK_WAIT_MS, LOCK_LEASE_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CachedResult(0, List.of());
        } catch (RuntimeException e) {
            LOG.warn("Không lấy được khóa {}: {}", LOCK_PREFIX + auctionId, e.getMessage());
            CachedResult result = computeOne(auctionId, cfg, now);
            writeCache(auctionId, result);
            return result;
        }
        if (!locked) {
            CachedResult again = readCache(auctionId);
            return again != null ? again : new CachedResult(0, List.of());
        }
        try {
            // Request khác có thể vừa tính xong trong lúc chờ khóa.
            CachedResult again = readCache(auctionId);
            if (again != null) {
                return again;
            }
            CachedResult result = computeOne(auctionId, cfg, now);
            writeCache(auctionId, result);
            return result;
        } finally {
            try {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (RuntimeException e) {
                LOG.debug("Không nhả được khóa {}: {}", LOCK_PREFIX + auctionId, e.getMessage());
            }
        }
    }

    private List<CoOccurrence> query(Long auctionId, CfConfig cfg, Instant now) {
        return coOccurrenceRepository.findCoOccurrences(
            auctionId,
            now.minus(Duration.ofDays(cfg.lookbackDays())),
            Duration.ofHours(cfg.windowHours()).toSeconds(),
            cfg.minInteractions(),
            cfg.maxItemsPerUser()
        );
    }

    private CachedResult computeOne(Long auctionId, CfConfig cfg, Instant now) {
        CachedResult result = group(query(auctionId, cfg, now), cfg.topSize()).get(auctionId);
        if (result != null) {
            return result;
        }
        // Không có cặp nào (phiên mới, hoặc chưa đủ min_interactions): vẫn trả n để FE/admin biết vì sao ẩn.
        long n = coOccurrenceRepository.countInterestedUsers(auctionId, now.minus(Duration.ofDays(cfg.lookbackDays())));
        return new CachedResult(n, List.of());
    }

    /** Nhóm theo phiên A, sắp theo sim giảm dần (hòa thì theo số người chung), giữ top {@code topSize}. */
    static Map<Long, CachedResult> group(List<CoOccurrence> rows, int topSize) {
        Map<Long, List<CoOccurrence>> byAuction = rows
            .stream()
            .collect(Collectors.groupingBy(CoOccurrence::auctionId, LinkedHashMap::new, Collectors.toList()));
        Map<Long, CachedResult> results = new LinkedHashMap<>();
        byAuction.forEach((auctionId, list) -> {
            List<ScoredItem> items = list
                .stream()
                .sorted((x, y) -> {
                    int c = Double.compare(y.sim(), x.sim());
                    if (c != 0) {
                        return c;
                    }
                    c = Long.compare(y.coUsers(), x.coUsers());
                    return c != 0 ? c : Long.compare(x.otherAuctionId(), y.otherAuctionId());
                })
                .limit(topSize)
                .map(r -> new ScoredItem(r.otherAuctionId(), round(r.sim())))
                .toList();
            results.put(auctionId, new CachedResult(list.get(0).interestedUsers(), items));
        });
        return results;
    }

    private static double round(double v) {
        return Math.round(v * 10000d) / 10000d;
    }

    private static Map<String, Object> response(boolean available, long n, List<Map<String, Object>> items) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("available", available);
        data.put("interestedUsers", n);
        data.put("items", items);
        return data;
    }

    private void writeCache(Long auctionId, CachedResult result) {
        try {
            String json = MAPPER.writeValueAsString(result);
            RBucket<String> bucket = redissonClient.getBucket(cacheKey(auctionId), StringCodec.INSTANCE);
            bucket.set(json, result.items().isEmpty() ? EMPTY_CACHE_TTL : CACHE_TTL);
        } catch (JsonProcessingException | RuntimeException e) {
            LOG.warn("Không ghi được cache {}: {}", cacheKey(auctionId), e.getMessage());
        }
    }

    /** null = chưa có cache (hoặc Redis lỗi / dữ liệu hỏng). */
    private CachedResult readCache(Long auctionId) {
        try {
            RBucket<String> bucket = redissonClient.getBucket(cacheKey(auctionId), StringCodec.INSTANCE);
            String raw = bucket.get();
            if (raw == null) {
                return null;
            }
            CachedResult result = MAPPER.readValue(raw, CachedResult.class);
            return result.items() == null ? new CachedResult(result.n(), List.of()) : result;
        } catch (JsonProcessingException | RuntimeException e) {
            LOG.warn("Không đọc được cache {}: {}", cacheKey(auctionId), e.getMessage());
            return null;
        }
    }
}
