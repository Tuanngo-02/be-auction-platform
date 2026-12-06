package com.auction.system.service;

import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.repository.ProductEmbeddingRepository.EmbeddingStateProjection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Vector nội dung sản phẩm giữ trong RAM, dùng chung cho "Phiên tương tự" và "Dành cho bạn".
 *
 * <ul>
 *   <li>Nạp lại sau mỗi lần đồng bộ; chỉ giữ vector của mô hình có NHIỀU dòng nhất (hòa thì giữ mô hình đang dùng), để lúc
 *       đang chuyển mô hình dở dang không bị mất phần lớn vector.</li>
 *   <li>Chỉ nhận vector hữu hạn, đúng số chiều phổ biến nhất của mô hình đó; mọi vector được chuẩn hóa L2 một lần khi nạp,
 *       nên {@link #dot} chính là cosine ở mọi nơi dùng.</li>
 * </ul>
 */
@Component
public class ProductVectorCache {

    private static final Logger LOG = LoggerFactory.getLogger(ProductVectorCache.class);

    private final ProductEmbeddingRepository embeddingRepository;

    private volatile Map<Long, float[]> vectors = Map.of();
    private volatile String model;
    private volatile boolean loaded;

    public ProductVectorCache(ProductEmbeddingRepository embeddingRepository) {
        this.embeddingRepository = embeddingRepository;
    }

    /** Nạp lại vector từ DB (chỉ nạp cột embedding của mô hình được chọn). */
    public synchronized void reload() {
        String chosen = chooseModel(embeddingRepository.findAllStates(), this.model);
        List<ProductEmbedding> rows = chosen == null ? List.of() : embeddingRepository.findByModel(chosen);

        // Số chiều phổ biến nhất trong mô hình được chọn; vector khác số chiều coi là hỏng.
        Map<Integer, Integer> dimCount = new HashMap<>();
        for (ProductEmbedding e : rows) {
            if (e.getEmbedding() != null && e.getEmbedding().length > 0) {
                dimCount.merge(e.getEmbedding().length, 1, Integer::sum);
            }
        }
        int dim = dimCount.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(0);

        Map<Long, float[]> next = new HashMap<>();
        int rejected = 0;
        for (ProductEmbedding e : rows) {
            float[] v = sanitize(e.getEmbedding(), dim);
            if (v == null) {
                rejected++;
                continue;
            }
            next.put(e.getProductId(), v);
        }
        this.vectors = Collections.unmodifiableMap(next);
        this.model = chosen;
        this.loaded = true;
        if (rejected > 0) {
            LOG.warn("Bỏ {} vector sản phẩm không hợp lệ (sai số chiều / NaN / bằng 0), model={}", rejected, chosen);
        }
        LOG.info("Loaded {} product vectors (model={}, dim={})", next.size(), chosen, dim);
    }

    /** Mô hình có nhiều dòng nhất; hòa thì ưu tiên mô hình đang dùng, sau đó theo tên (ổn định). */
    static String chooseModel(List<EmbeddingStateProjection> states, String current) {
        Map<String, Integer> count = new HashMap<>();
        for (EmbeddingStateProjection s : states) {
            if (s.getModel() != null) {
                count.merge(s.getModel(), 1, Integer::sum);
            }
        }
        String best = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : count.entrySet()) {
            int c = e.getValue();
            boolean better =
                c > bestCount ||
                (c == bestCount &&
                    (Objects.equals(e.getKey(), current) || (!Objects.equals(best, current) && e.getKey().compareTo(best) < 0)));
            if (better) {
                best = e.getKey();
                bestCount = c;
            }
        }
        return best;
    }

    /**
     * Bản sao đã chuẩn hóa L2; null nếu vector rỗng, sai số chiều ({@code expectedDim} &gt; 0), có NaN/Infinity hoặc có độ dài 0.
     *
     * @param expectedDim 0 = không kiểm tra số chiều
     */
    public static float[] sanitize(float[] v, int expectedDim) {
        if (v == null || v.length == 0 || (expectedDim > 0 && v.length != expectedDim)) {
            return null;
        }
        double norm = 0;
        for (float x : v) {
            if (!Float.isFinite(x)) {
                return null;
            }
            norm += (double) x * x;
        }
        if (!(norm > 0) || !Double.isFinite(norm)) {
            return null;
        }
        double inv = 1 / Math.sqrt(norm);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = (float) (v[i] * inv);
        }
        return out;
    }

    /** Vector của sản phẩm; null nếu chưa có. Lần gọi đầu tiên tự nạp từ DB. */
    public float[] vectorOf(Long productId) {
        return snapshot().get(productId);
    }

    /** Toàn bộ vector hiện có (không đổi được). */
    public Map<Long, float[]> snapshot() {
        if (!loaded) {
            reload();
        }
        return vectors;
    }

    /** Mô hình của các vector đang giữ (null nếu chưa có vector nào). */
    public String model() {
        snapshot();
        return model;
    }

    public int size() {
        return vectors.size();
    }

    /** Tích vô hướng (= cosine vì vector đã chuẩn hóa L2 khi nạp). */
    public static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += (double) a[i] * b[i];
        }
        return sum;
    }
}
