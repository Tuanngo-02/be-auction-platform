package com.auction.system.service;

import com.auction.system.domain.SystemConfiguration;
import com.auction.system.repository.SystemConfigurationRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Đọc trọng số "Phiên tương tự" trong {@code system_configuration}; thiếu hoặc sai định dạng thì dùng mặc định. */
@Service
@Transactional(readOnly = true)
public class ContentConfigService {

    public static final String KEY_WEIGHT_CATEGORY = "content.weight.category";
    public static final String KEY_WEIGHT_BRAND = "content.weight.brand";
    public static final String KEY_TOP_SIZE = "content.top_size";

    /** 0.05 (trước đây 0.1): tên danh mục đã nằm trong văn bản E5 nên giảm điểm cộng để tránh tính trùng. */
    public static final double DEFAULT_WEIGHT_CATEGORY = 0.05;
    public static final double DEFAULT_WEIGHT_BRAND = 0.1;
    public static final int DEFAULT_TOP_SIZE = 10;
    public static final int MAX_TOP_SIZE = 50;

    private static final List<String> KEYS = List.of(KEY_WEIGHT_CATEGORY, KEY_WEIGHT_BRAND, KEY_TOP_SIZE);
    private static final Logger LOG = LoggerFactory.getLogger(ContentConfigService.class);

    public record ContentConfig(double weightCategory, double weightBrand, int topSize) {
        public static ContentConfig defaults() {
            return new ContentConfig(DEFAULT_WEIGHT_CATEGORY, DEFAULT_WEIGHT_BRAND, DEFAULT_TOP_SIZE);
        }
    }

    private final SystemConfigurationRepository repository;

    public ContentConfigService(SystemConfigurationRepository repository) {
        this.repository = repository;
    }

    public ContentConfig getConfig() {
        Map<String, String> values = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, SystemConfiguration::getConfigValue, (a, b) -> a));
        return new ContentConfig(
            readWeight(values, KEY_WEIGHT_CATEGORY, DEFAULT_WEIGHT_CATEGORY),
            readWeight(values, KEY_WEIGHT_BRAND, DEFAULT_WEIGHT_BRAND),
            readTopSize(values)
        );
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
