package com.auction.system.service;

import com.auction.system.domain.SystemConfiguration;
import com.auction.system.repository.SystemConfigurationRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đọc / ghi trọng số công thức "Phiên hot" trong bảng {@code system_configuration}.
 * Khóa thiếu hoặc sai định dạng thì dùng giá trị mặc định để việc xếp hạng không bao giờ bị dừng.
 */
@Service
@Transactional(readOnly = true)
public class PopularityConfigService {

    public static final String KEY_WEIGHT_BIDDER = "popularity.weight.bidder";
    public static final String KEY_WEIGHT_PRICE = "popularity.weight.price";
    public static final String KEY_WEIGHT_TIME = "popularity.weight.time";
    public static final String KEY_TOP_SIZE = "popularity.top_size";

    public static final double DEFAULT_WEIGHT_BIDDER = 1;
    public static final double DEFAULT_WEIGHT_PRICE = 1;
    public static final double DEFAULT_WEIGHT_TIME = 4;
    public static final int DEFAULT_TOP_SIZE = 10;
    public static final int MAX_TOP_SIZE = 50;

    private static final List<String> KEYS = List.of(KEY_WEIGHT_BIDDER, KEY_WEIGHT_PRICE, KEY_WEIGHT_TIME, KEY_TOP_SIZE);
    private static final Logger LOG = LoggerFactory.getLogger(PopularityConfigService.class);

    /** Bộ tham số dùng cho một lần tính điểm. */
    public record PopularityConfig(double weightBidder, double weightPrice, double weightTime, int topSize) {
        public static PopularityConfig defaults() {
            return new PopularityConfig(DEFAULT_WEIGHT_BIDDER, DEFAULT_WEIGHT_PRICE, DEFAULT_WEIGHT_TIME, DEFAULT_TOP_SIZE);
        }
    }

    private final SystemConfigurationRepository repository;

    public PopularityConfigService(SystemConfigurationRepository repository) {
        this.repository = repository;
    }

    public PopularityConfig getConfig() {
        Map<String, String> values = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, SystemConfiguration::getConfigValue, (a, b) -> a));
        return new PopularityConfig(
            readWeight(values, KEY_WEIGHT_BIDDER, DEFAULT_WEIGHT_BIDDER),
            readWeight(values, KEY_WEIGHT_PRICE, DEFAULT_WEIGHT_PRICE),
            readWeight(values, KEY_WEIGHT_TIME, DEFAULT_WEIGHT_TIME),
            readTopSize(values)
        );
    }

    /** Ghi đè cả 4 tham số (đã được kiểm tra hợp lệ ở tầng gọi). */
    @Transactional
    public PopularityConfig save(PopularityConfig config) {
        Map<String, SystemConfiguration> existing = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, Function.identity()));
        upsert(existing, KEY_WEIGHT_BIDDER, format(config.weightBidder()));
        upsert(existing, KEY_WEIGHT_PRICE, format(config.weightPrice()));
        upsert(existing, KEY_WEIGHT_TIME, format(config.weightTime()));
        upsert(existing, KEY_TOP_SIZE, String.valueOf(config.topSize()));
        return getConfig();
    }

    private void upsert(Map<String, SystemConfiguration> existing, String key, String value) {
        SystemConfiguration row = existing.getOrDefault(key, new SystemConfiguration(key, value));
        row.setConfigValue(value);
        repository.save(row);
    }

    private static String format(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private static double readWeight(Map<String, String> values, String key, double fallback) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            double v = Double.parseDouble(raw.trim());
            if (Double.isFinite(v) && v >= 0) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", key, raw, fallback);
        return fallback;
    }

    private static int readTopSize(Map<String, String> values) {
        String raw = values.get(KEY_TOP_SIZE);
        if (raw == null) {
            return DEFAULT_TOP_SIZE;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            if (v >= 1 && v <= MAX_TOP_SIZE) {
                return v;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", KEY_TOP_SIZE, raw, DEFAULT_TOP_SIZE);
        return DEFAULT_TOP_SIZE;
    }
}
