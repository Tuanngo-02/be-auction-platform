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

/** Đọc tham số "Dành cho bạn" ({@code personal.*}) trong {@code system_configuration}; thiếu hoặc sai thì dùng mặc định. */
@Service
@Transactional(readOnly = true)
public class PersonalConfigService {

    public static final String KEY_HALF_LIFE = "personal.half_life_actions";
    public static final String KEY_MAX_HISTORY = "personal.max_history";
    public static final String KEY_WEIGHT_CATEGORY = "personal.weight.category";
    public static final String KEY_WEIGHT_BRAND = "personal.weight.brand";
    public static final String KEY_MIN_ACTIONS = "personal.min_actions";
    public static final String KEY_TOP_SIZE = "personal.top_size";
    public static final String KEY_EVENT_BID = "personal.event.bid";
    public static final String KEY_EVENT_JOIN = "personal.event.join";
    public static final String KEY_EVENT_WATCH = "personal.event.watch";
    public static final String KEY_EVENT_VIEW = "personal.event.view";
    public static final String KEY_MAX_CATEGORIES = "personal.interests.max_categories";
    public static final String KEY_DIVERSITY_LAMBDA = "personal.diversity.lambda";
    public static final String KEY_DIVERSITY_POOL_SIZE = "personal.diversity.pool_size";
    public static final String KEY_WEIGHT_PRICE = "personal.weight.price";
    public static final String KEY_PRICE_MIN_ITEMS = "personal.price.min_items";
    public static final String KEY_PRICE_MIN_SIGMA = "personal.price.min_sigma";

    public static final int MAX_TOP_SIZE = 50;
    public static final int MAX_DIVERSITY_POOL_SIZE = 200;

    private static final List<String> KEYS = List.of(
        KEY_HALF_LIFE,
        KEY_MAX_HISTORY,
        KEY_WEIGHT_CATEGORY,
        KEY_WEIGHT_BRAND,
        KEY_MIN_ACTIONS,
        KEY_TOP_SIZE,
        KEY_EVENT_BID,
        KEY_EVENT_JOIN,
        KEY_EVENT_WATCH,
        KEY_EVENT_VIEW,
        KEY_MAX_CATEGORIES,
        KEY_DIVERSITY_LAMBDA,
        KEY_DIVERSITY_POOL_SIZE,
        KEY_WEIGHT_PRICE,
        KEY_PRICE_MIN_ITEMS,
        KEY_PRICE_MIN_SIGMA
    );
    private static final Logger LOG = LoggerFactory.getLogger(PersonalConfigService.class);

    /**
     * @param halfLife     số hành động để trọng số giảm còn một nửa (H)
     * @param maxHistory   số phiên gần nhất đưa vào vector (N)
     * @param minActions   số phiên tối thiểu trong lịch sử để dùng nguồn HISTORY
     * @param diversityLambda   MMR: 1 = chỉ theo điểm (như trước), nhỏ hơn = đa dạng hơn
     * @param diversityPoolSize số ứng viên tốt nhất đưa vào MMR (không nhỏ hơn topSize)
     * @param weightPrice       trọng số điểm "hợp tầm giá" exp(−z²/2)
     * @param priceMinItems     số phiên có giá tối thiểu trong lịch sử để tính tầm giá
     * @param priceMinSigma     sàn của độ lệch chuẩn ln(giá)
     */
    public record PersonalConfig(
        double halfLife,
        int maxHistory,
        double weightCategory,
        double weightBrand,
        int minActions,
        int topSize,
        double eventBid,
        double eventJoin,
        double eventWatch,
        double eventView,
        int maxCategories,
        double diversityLambda,
        int diversityPoolSize,
        double weightPrice,
        int priceMinItems,
        double priceMinSigma
    ) {
        public static PersonalConfig defaults() {
            return new PersonalConfig(1, 10, 0.05, 0.1, 1, 10, 5, 4, 3, 1, 5, 0.7, 50, 0.1, 2, 0.5);
        }

        /** Trọng số của một loại hành động (UNWATCH và loại lạ = 0). */
        public double eventWeight(String eventType) {
            return switch (eventType) {
                case UserEventService.BID -> eventBid;
                case UserEventService.JOIN -> eventJoin;
                case UserEventService.WATCH -> eventWatch;
                case UserEventService.VIEW -> eventView;
                default -> 0;
            };
        }
    }

    private final SystemConfigurationRepository repository;

    public PersonalConfigService(SystemConfigurationRepository repository) {
        this.repository = repository;
    }

    public PersonalConfig getConfig() {
        Map<String, String> v = repository
            .findByConfigKeyIn(KEYS)
            .stream()
            .collect(Collectors.toMap(SystemConfiguration::getConfigKey, SystemConfiguration::getConfigValue, (a, b) -> a));
        PersonalConfig d = PersonalConfig.defaults();
        int topSize = readInt(v, KEY_TOP_SIZE, d.topSize(), 1, MAX_TOP_SIZE);
        return new PersonalConfig(
            readDouble(v, KEY_HALF_LIFE, d.halfLife(), 0.0001, 1000),
            readInt(v, KEY_MAX_HISTORY, d.maxHistory(), 1, 100),
            readDouble(v, KEY_WEIGHT_CATEGORY, d.weightCategory(), 0, 1000),
            readDouble(v, KEY_WEIGHT_BRAND, d.weightBrand(), 0, 1000),
            readInt(v, KEY_MIN_ACTIONS, d.minActions(), 1, 100),
            topSize,
            readDouble(v, KEY_EVENT_BID, d.eventBid(), 0, 1000),
            readDouble(v, KEY_EVENT_JOIN, d.eventJoin(), 0, 1000),
            readDouble(v, KEY_EVENT_WATCH, d.eventWatch(), 0, 1000),
            readDouble(v, KEY_EVENT_VIEW, d.eventView(), 0, 1000),
            readInt(v, KEY_MAX_CATEGORIES, d.maxCategories(), 1, 50),
            readDouble(v, KEY_DIVERSITY_LAMBDA, d.diversityLambda(), 0, 1),
            readInt(v, KEY_DIVERSITY_POOL_SIZE, Math.max(d.diversityPoolSize(), topSize), topSize, MAX_DIVERSITY_POOL_SIZE),
            readDouble(v, KEY_WEIGHT_PRICE, d.weightPrice(), 0, 1000),
            readInt(v, KEY_PRICE_MIN_ITEMS, d.priceMinItems(), 1, 100),
            readDouble(v, KEY_PRICE_MIN_SIGMA, d.priceMinSigma(), 0.01, 10)
        );
    }

    private static double readDouble(Map<String, String> values, String key, double fallback, double min, double max) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            double x = Double.parseDouble(raw.trim());
            if (Double.isFinite(x) && x >= min && x <= max) {
                return x;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", key, raw, fallback);
        return fallback;
    }

    private static int readInt(Map<String, String> values, String key, int fallback, int min, int max) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            int x = Integer.parseInt(raw.trim());
            if (x >= min && x <= max) {
                return x;
            }
        } catch (NumberFormatException ignored) {
            // rơi xuống cảnh báo bên dưới
        }
        LOG.warn("Giá trị cấu hình {}='{}' không hợp lệ, dùng mặc định {}", key, raw, fallback);
        return fallback;
    }
}
