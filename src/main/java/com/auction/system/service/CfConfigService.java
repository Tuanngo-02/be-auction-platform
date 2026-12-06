package com.auction.system.service;

import com.auction.system.domain.SystemConfiguration;
import com.auction.system.repository.SystemConfigurationRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc / ghi tham số "Người xem phiên này cũng quan tâm" (CF item-based) trong bảng {@code system_configuration}.
 * Khóa thiếu hoặc sai định dạng thì dùng giá trị mặc định để việc gợi ý không bao giờ bị dừng.
 */
@Service
@Transactional(readOnly = true)
public class CfConfigService {

    public static final String KEY_WINDOW_HOURS = "cf.window_hours";
    public static final String KEY_MIN_INTERACTIONS = "cf.min_interactions";
    public static final String KEY_TOP_SIZE = "cf.top_size";
    public static final String KEY_MIN_ITEMS_TO_SHOW = "cf.min_items_to_show";
    public static final String KEY_LOOKBACK_DAYS = "cf.lookback_days";
    public static final String KEY_MAX_ITEMS_PER_USER = "cf.max_items_per_user";

    public static final int DEFAULT_WINDOW_HOURS = 24;
    public static final int DEFAULT_MIN_INTERACTIONS = 5;
    public static final int DEFAULT_TOP_SIZE = 10;
    public static final int DEFAULT_MIN_ITEMS_TO_SHOW = 3;
    public static final int DEFAULT_LOOKBACK_DAYS = 30;
    public static final int DEFAULT_MAX_ITEMS_PER_USER = 50;

    public static final int MAX_WINDOW_HOURS = 168;
    public static final int MAX_TOP_SIZE = 50;
    public static final int MAX_LOOKBACK_DAYS = 365;
    public static final int MAX_ITEMS_PER_USER = 1000;
    public static final int MAX_MIN_INTERACTIONS = 100000;

    private static final List<String> KEYS = List.of(
        KEY_WINDOW_HOURS,
        KEY_MIN_INTERACTIONS,
        KEY_TOP_SIZE,
        KEY_MIN_ITEMS_TO_SHOW,
        KEY_LOOKBACK_DAYS,
        KEY_MAX_ITEMS_PER_USER
    );
    private static final Logger LOG = LoggerFactory.getLogger(CfConfigService.class);

    /** Bộ tham số dùng cho một lần tính. */
    public record CfConfig(int windowHours, int minInteractions, int topSize, int minItemsToShow, int lookbackDays, int maxItemsPerUser) {
        public static CfConfig defaults() {
            return new CfConfig(
                DEFAULT_WINDOW_HOURS,
                DEFAULT_MIN_INTERACTIONS,
                DEFAULT_TOP_SIZE,
                DEFAULT_MIN_ITEMS_TO_SHOW,
                DEFAULT_LOOKBACK_DAYS,
                DEFAULT_MAX_ITEMS_PER_USER
            );
        }
    }

    private final SystemConfigurationRepository repository;

    public CfConfigService(SystemConfigurationRepository repository) {
        this.repository = repository;
    }

    public CfConfig getConfig() {
        Map<String, String> values = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, SystemConfiguration::getConfigValue, (a, b) -> a));
        return new CfConfig(
            readInt(values, KEY_WINDOW_HOURS, DEFAULT_WINDOW_HOURS, MAX_WINDOW_HOURS),
            readInt(values, KEY_MIN_INTERACTIONS, DEFAULT_MIN_INTERACTIONS, MAX_MIN_INTERACTIONS),
            readInt(values, KEY_TOP_SIZE, DEFAULT_TOP_SIZE, MAX_TOP_SIZE),
            readInt(values, KEY_MIN_ITEMS_TO_SHOW, DEFAULT_MIN_ITEMS_TO_SHOW, MAX_TOP_SIZE),
            readInt(values, KEY_LOOKBACK_DAYS, DEFAULT_LOOKBACK_DAYS, MAX_LOOKBACK_DAYS),
            readInt(values, KEY_MAX_ITEMS_PER_USER, DEFAULT_MAX_ITEMS_PER_USER, MAX_ITEMS_PER_USER)
        );
    }

    /** Ghi đè cả 6 tham số (đã được kiểm tra hợp lệ ở tầng gọi). */
    @Transactional
    public CfConfig save(CfConfig config) {
        Map<String, SystemConfiguration> existing = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, Function.identity()));
        upsert(existing, KEY_WINDOW_HOURS, config.windowHours());
        upsert(existing, KEY_MIN_INTERACTIONS, config.minInteractions());
        upsert(existing, KEY_TOP_SIZE, config.topSize());
        upsert(existing, KEY_MIN_ITEMS_TO_SHOW, config.minItemsToShow());
        upsert(existing, KEY_LOOKBACK_DAYS, config.lookbackDays());
        upsert(existing, KEY_MAX_ITEMS_PER_USER, config.maxItemsPerUser());
        return getConfig();
    }

    private void upsert(Map<String, SystemConfiguration> existing, String key, int value) {
        SystemConfiguration row = existing.getOrDefault(key, new SystemConfiguration(key, String.valueOf(value)));
        row.setConfigValue(String.valueOf(value));
        repository.save(row);
    }

    private static int readInt(Map<String, String> values, String key, int fallback, int max) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            if (v >= 1 && v <= max) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", key, raw, fallback);
        return fallback;
    }
}
