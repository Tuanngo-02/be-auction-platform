package com.auction.system.service;

import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.ProductEmbeddingRepository;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Vector nội dung sản phẩm giữ trong RAM, dùng chung cho "Phiên tương tự" và "Dành cho bạn".
 * Nạp lại sau mỗi lần đồng bộ; chỉ giữ vector của mô hình được cập nhật gần nhất.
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

    /** Nạp lại toàn bộ vector từ DB. */
    public synchronized void reload() {
        List<ProductEmbedding> rows = embeddingRepository.findAll();
        String latestModel = rows
            .stream()
            .filter(e -> e.getUpdatedAt() != null)
            .max(Comparator.comparing(ProductEmbedding::getUpdatedAt))
            .map(ProductEmbedding::getModel)
            .orElse(null);
        Map<Long, float[]> next = new HashMap<>();
        for (ProductEmbedding e : rows) {
            if (Objects.equals(latestModel, e.getModel()) && e.getEmbedding() != null && e.getEmbedding().length > 0) {
                next.put(e.getProductId(), e.getEmbedding());
            }
        }
        this.vectors = Collections.unmodifiableMap(next);
        this.model = latestModel;
        this.loaded = true;
        LOG.info("Loaded {} product vectors (model={})", next.size(), latestModel);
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

    /** Tích vô hướng (= cosine vì vector đã chuẩn hóa L2). */
    public static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += (double) a[i] * b[i];
        }
        return sum;
    }
}
