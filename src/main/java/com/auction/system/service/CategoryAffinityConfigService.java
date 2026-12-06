package com.auction.system.service;

import com.auction.system.domain.SystemConfiguration;
import com.auction.system.repository.SystemConfigurationRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc tham số "Khám phá theo danh mục liên quan" trong bảng {@code system_configuration} (khóa {@code cf.category.*}).
 * Khóa thiếu hoặc sai định dạng thì dùng giá trị mặc định để "Dành cho bạn" không bao giờ bị dừng.
 */
@Service
@Transactional(readOnly = true)
public class CategoryAffinityConfigService {

    public static final String KEY_EXPLORE_SLOTS = "cf.category.explore_slots";
    public static final String KEY_EXPLORE_POSITIONS = "cf.category.explore_positions";
    public static final String KEY_MIN_CO_USERS = "cf.category.min_co_users";
    public static final String KEY_MIN_SIMILARITY = "cf.category.min_similarity";
    public static final String KEY_TOP_RELATED = "cf.category.top_related";
    public static final String KEY_LOOKBACK_DAYS = "cf.category.lookback_days";
    public static final String KEY_LIKED_THRESHOLD = "cf.category.liked_threshold";

    public static final int DEFAULT_EXPLORE_SLOTS = 2;
    public static final List<Integer> DEFAULT_EXPLORE_POSITIONS = List.of(4, 8);
    public static final int DEFAULT_MIN_CO_USERS = 3;
    public static final double DEFAULT_MIN_SIMILARITY = 0.05;
    public static final int DEFAULT_TOP_RELATED = 2;
    public static final int DEFAULT_LOOKBACK_DAYS = 90;
    public static final double DEFAULT_LIKED_THRESHOLD = 0.2;

    public static final int MAX_EXPLORE_SLOTS = 10;
    public static final int MAX_POSITION = 50;
    public static final int MAX_TOP_RELATED = 20;
    public static final int MAX_LOOKBACK_DAYS = 3650;

    private static final List<String> KEYS = List.of(
        KEY_EXPLORE_SLOTS,
        KEY_EXPLORE_POSITIONS,
        KEY_MIN_CO_USERS,
        KEY_MIN_SIMILARITY,
        KEY_TOP_RELATED,
        KEY_LOOKBACK_DAYS,
        KEY_LIKED_THRESHOLD
    );
    private static final Logger LOG = LoggerFactory.getLogger(CategoryAffinityConfigService.class);

    /**
     * Bộ tham số dùng cho một lần tính.
     *
     * @param explorePositions vị trí 1-based, tăng dần, không trùng, không có vị trí 1
     */
    public record CategoryAffinityConfig(
        int exploreSlots,
        List<Integer> explorePositions,
        int minCoUsers,
        double minSimilarity,
        int topRelated,
        int lookbackDays,
        double likedThreshold
    ) {
        public static CategoryAffinityConfig defaults() {
            return new CategoryAffinityConfig(
                DEFAULT_EXPLORE_SLOTS,
                DEFAULT_EXPLORE_POSITIONS,
                DEFAULT_MIN_CO_USERS,
                DEFAULT_MIN_SIMILARITY,
                DEFAULT_TOP_RELATED,
                DEFAULT_LOOKBACK_DAYS,
                DEFAULT_LIKED_THRESHOLD
            );
        }
    }

    private final SystemConfigurationRepository repository;

    public CategoryAffinityConfigService(SystemConfigurationRepository repository) {
        this.repository = repository;
    }

    public CategoryAffinityConfig getConfig() {
        Map<String, String> values = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, SystemConfiguration::getConfigValue, (a, b) -> a));
        return new CategoryAffinityConfig(
            readInt(values, KEY_EXPLORE_SLOTS, DEFAULT_EXPLORE_SLOTS, 0, MAX_EXPLORE_SLOTS),
            readPositions(values.get(KEY_EXPLORE_POSITIONS)),
            readInt(values, KEY_MIN_CO_USERS, DEFAULT_MIN_CO_USERS, 1, Integer.MAX_VALUE),
            readDouble(values, KEY_MIN_SIMILARITY, DEFAULT_MIN_SIMILARITY),
            readInt(values, KEY_TOP_RELATED, DEFAULT_TOP_RELATED, 1, MAX_TOP_RELATED),
            readInt(values, KEY_LOOKBACK_DAYS, DEFAULT_LOOKBACK_DAYS, 1, MAX_LOOKBACK_DAYS),
            readDouble(values, KEY_LIKED_THRESHOLD, DEFAULT_LIKED_THRESHOLD)
        );
    }

    /** "4,8" → [4, 8]; bỏ vị trí 1 (không đặt khám phá ở đầu danh sách), trùng hoặc ngoài [2, 50]. */
    static List<Integer> readPositions(String raw) {
        if (raw == null) {
            return DEFAULT_EXPLORE_POSITIONS;
        }
        TreeSet<Integer> positions = new TreeSet<>();
        for (String part : raw.split(",")) {
            try {
                int p = Integer.parseInt(part.trim());
                if (p >= 2 && p <= MAX_POSITION) {
                    positions.add(p);
                }
            } catch (NumberFormatException ignored) {
                // bỏ phần tử lỗi
            }
        }
        if (positions.isEmpty()) {
            LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", KEY_EXPLORE_POSITIONS, raw, DEFAULT_EXPLORE_POSITIONS);
            return DEFAULT_EXPLORE_POSITIONS;
        }
        return List.copyOf(new ArrayList<>(positions));
    }

    private static int readInt(Map<String, String> values, String key, int fallback, int min, int max) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            if (v >= min && v <= max) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", key, raw, fallback);
        return fallback;
    }

    /** Số thực trong [0, 1]. */
    private static double readDouble(Map<String, String> values, String key, double fallback) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            double v = Double.parseDouble(raw.trim());
            if (Double.isFinite(v) && v >= 0 && v <= 1) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", key, raw, fallback);
        return fallback;
    }
}
