package com.auction.system.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Đo hiệu quả phần khám phá của "Dành cho bạn".
 *
 * <ul>
 *   <li>Lượt hiển thị: bộ đếm Redis {@code metrics:foryou:impression:PERSONAL} / {@code ...:EXPLORE}, tăng theo số thẻ mỗi lần trả /for-you.</li>
 *   <li>Lượt bấm: lượt VIEW có {@code user_event.ref} = foryou_personal / foryou_explore; một người bấm cùng một phiên
 *       nhiều lần trong ngày chỉ tính 1 (trang chi tiết tự tải lại định kỳ nên ghi nhiều VIEW).</li>
 *   <li>Tỉ lệ bấm = lượt bấm / lượt hiển thị.</li>
 * </ul>
 */
@Service
public class ExploreMetricsService {

    public static final String KEY_PREFIX = "metrics:foryou:impression:";
    public static final String REF_PERSONAL = "foryou_personal";
    public static final String REF_EXPLORE = "foryou_explore";

    private static final Logger LOG = LoggerFactory.getLogger(ExploreMetricsService.class);
    private static final List<String> REASONS = List.of(
        PersonalRecommendationService.REASON_PERSONAL,
        PersonalRecommendationService.REASON_EXPLORE
    );

    private final RedissonClient redissonClient;
    private final JdbcTemplate jdbc;

    public ExploreMetricsService(RedissonClient redissonClient, JdbcTemplate jdbc) {
        this.redissonClient = redissonClient;
        this.jdbc = jdbc;
    }

    /** Ref hợp lệ của lượt xem đến từ "Dành cho bạn"; giá trị khác → null. */
    public static String normalizeRef(String ref) {
        if (ref == null) {
            return null;
        }
        String r = ref.trim();
        return REF_PERSONAL.equals(r) || REF_EXPLORE.equals(r) ? r : null;
    }

    /** Tăng bộ đếm hiển thị theo {@code reason} của từng thẻ. Lỗi Redis chỉ ghi log. */
    public void recordImpressions(List<Map<String, Object>> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        long personal = items
            .stream()
            .filter(c -> PersonalRecommendationService.REASON_PERSONAL.equals(c.get("reason")))
            .count();
        long explore = items
            .stream()
            .filter(c -> PersonalRecommendationService.REASON_EXPLORE.equals(c.get("reason")))
            .count();
        try {
            if (personal > 0) {
                counter(PersonalRecommendationService.REASON_PERSONAL).addAndGet(personal);
            }
            if (explore > 0) {
                counter(PersonalRecommendationService.REASON_EXPLORE).addAndGet(explore);
            }
        } catch (RuntimeException e) {
            LOG.warn("Không ghi được lượt hiển thị Dành cho bạn: {}", e.getMessage());
        }
    }

    /** {PERSONAL: {impressions, clicks, clickRate}, EXPLORE: {...}}; clickRate = null khi chưa có lượt hiển thị. */
    public Map<String, Object> getMetrics() {
        Map<String, Long> clicks = new LinkedHashMap<>();
        jdbc.query(
            "SELECT ref, COUNT(*) AS clicks FROM (" +
                "  SELECT DISTINCT user_id, auction_id, ref, CAST(created_at AS date) AS d FROM user_event" +
                "  WHERE event_type = 'VIEW' AND ref IN (?, ?)" +
                ") x GROUP BY ref",
            rs -> {
                clicks.put(rs.getString("ref"), rs.getLong("clicks"));
            },
            REF_PERSONAL,
            REF_EXPLORE
        );
        Map<String, Object> result = new LinkedHashMap<>();
        for (String reason : REASONS) {
            long impressions = readCounter(reason);
            long c = clicks.getOrDefault(PersonalRecommendationService.REASON_EXPLORE.equals(reason) ? REF_EXPLORE : REF_PERSONAL, 0L);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("impressions", impressions);
            m.put("clicks", c);
            m.put("clickRate", impressions > 0 ? Math.round(((double) c / impressions) * 10000d) / 10000d : null);
            result.put(reason, m);
        }
        return result;
    }

    /** Xóa bộ đếm hiển thị (test). */
    public void resetImpressions() {
        for (String reason : REASONS) {
            try {
                counter(reason).delete();
            } catch (RuntimeException e) {
                LOG.warn("Không xóa được bộ đếm {}: {}", reason, e.getMessage());
            }
        }
    }

    private long readCounter(String reason) {
        try {
            return counter(reason).get();
        } catch (RuntimeException e) {
            LOG.warn("Không đọc được bộ đếm {}: {}", reason, e.getMessage());
            return 0;
        }
    }

    private RAtomicLong counter(String reason) {
        return redissonClient.getAtomicLong(KEY_PREFIX + reason);
    }
}
