package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Category;
import com.auction.system.domain.Product;
import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.repository.ProductEmbeddingRepository.EmbeddingStateProjection;
import com.auction.system.repository.ProductRepository;
import com.auction.system.service.AiRecommendClient.EmbedItem;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Đồng bộ vector nội dung của sản phẩm APPROVED với ai-recommend-service.
 * Kèm vector sở thích người dùng (xem {@link UserInterestEmbeddingService}).
 * Văn bản gửi sang E5: tên (đã có tiền tố danh mục, ví dụ "Gốm sứ: Lọ sứ men lam cổ") + thương hiệu + mô tả.
 * Chỉ gửi sản phẩm chưa có vector, đã đổi nội dung (source_hash) hoặc được sinh bằng mô hình khác; vì hash tính trên
 * tên đã có tiền tố nên đổi danh mục của sản phẩm hoặc đổi tên danh mục cũng làm vector được tạo lại.
 * Dịch vụ AI tắt/lỗi thì bỏ qua lượt này, lượt sau thử lại.
 */
@Service
public class ProductEmbeddingSyncService {

    public static final int BATCH_SIZE = 64;
    static final String APPROVED = "APPROVED";

    private static final Logger LOG = LoggerFactory.getLogger(ProductEmbeddingSyncService.class);

    /** Kết quả một lượt đồng bộ (dùng cho log và test). */
    public record SyncResult(int candidates, int embedded, boolean skipped) {
        static SyncResult skip() {
            return new SyncResult(0, 0, true);
        }
    }

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductEmbeddingRepository embeddingRepository;
    private final AiRecommendClient client;
    private final ProductVectorCache vectorCache;
    private final UserInterestEmbeddingService interestEmbeddingService;
    private final ApplicationProperties.AiRecommend props;

    public ProductEmbeddingSyncService(
        ProductRepository productRepository,
        CategoryRepository categoryRepository,
        ProductEmbeddingRepository embeddingRepository,
        AiRecommendClient client,
        ProductVectorCache vectorCache,
        UserInterestEmbeddingService interestEmbeddingService,
        ApplicationProperties applicationProperties
    ) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.embeddingRepository = embeddingRepository;
        this.client = client;
        this.vectorCache = vectorCache;
        this.interestEmbeddingService = interestEmbeddingService;
        this.props = applicationProperties.getAiRecommend();
    }

    @Scheduled(fixedDelayString = "${application.ai-recommend.sync-ms:120000}", initialDelay = 20000)
    public void scheduledSync() {
        if (!props.isEnabled()) {
            return;
        }
        try {
            SyncResult result = sync();
            if (!result.skipped() && result.candidates() > 0) {
                LOG.info("Product embedding sync: {} changed, {} embedded", result.candidates(), result.embedded());
            }
        } catch (RuntimeException e) {
            LOG.warn("Product embedding sync failed: {}", e.getMessage());
        }
    }

    public SyncResult sync() {
        Optional<String> modelOpt = client.currentModel();
        if (modelOpt.isEmpty()) {
            LOG.debug("AI recommend service not ready, skip embedding sync");
            return SyncResult.skip();
        }
        String model = modelOpt.orElseThrow();

        Specification<Product> approved = (root, query, cb) -> cb.equal(root.get("approvalStatus"), APPROVED);
        List<Product> products = productRepository.findAll(approved);
        Map<Long, EmbeddingStateProjection> states = embeddingRepository
            .findAllStates()
            .stream()
            .collect(Collectors.toMap(EmbeddingStateProjection::getProductId, Function.identity()));

        // Nạp tên danh mục một lần mỗi lượt đồng bộ.
        Map<Long, String> categoryNames = new HashMap<>();
        for (Category c : categoryRepository.findAll()) {
            if (c.getId() != null && c.getCategoryName() != null) {
                categoryNames.put(c.getId(), c.getCategoryName());
            }
        }

        List<EmbedItem> pending = new ArrayList<>();
        Map<Long, String> hashes = new HashMap<>();
        for (Product p : products) {
            ProductInfoFormat.Parts parts = ProductInfoFormat.parse(p.getProductInformation());
            String name = StringUtils.trimToEmpty(parts.name());
            String brand = StringUtils.trimToEmpty(parts.brand());
            String description = StringUtils.trimToEmpty(parts.description());
            if (name.isEmpty() && brand.isEmpty() && description.isEmpty()) {
                continue; // kiểm tra TRƯỚC khi thêm tiền tố danh mục
            }
            String embedName = embedName(categoryNames.get(p.getCategoryId()), name);
            String hash = sourceHash(embedName, brand, description);
            EmbeddingStateProjection state = states.get(p.getId());
            if (state != null && Objects.equals(state.getSourceHash(), hash) && Objects.equals(state.getModel(), model)) {
                continue;
            }
            hashes.put(p.getId(), hash);
            pending.add(new EmbedItem(p.getId(), embedName, brand, description));
        }

        int embedded = 0;
        for (int from = 0; from < pending.size(); from += BATCH_SIZE) {
            List<EmbedItem> batch = pending.subList(from, Math.min(from + BATCH_SIZE, pending.size()));
            Map<Long, float[]> vectors = client.embed(batch);
            if (vectors.isEmpty()) {
                LOG.warn("AI recommend /embed returned nothing for batch of {} products, retry next run", batch.size());
                break;
            }
            Instant now = Instant.now();
            List<ProductEmbedding> rows = new ArrayList<>();
            for (EmbedItem item : batch) {
                float[] vector = vectors.get(item.id());
                if (vector != null) {
                    rows.add(new ProductEmbedding(item.id(), model, hashes.get(item.id()), vector, now));
                }
            }
            embeddingRepository.saveAll(rows);
            embedded += rows.size();
        }

        if (embedded > 0) {
            vectorCache.reload();
        }

        // Vector sở thích người dùng ("Dành cho bạn"): cùng quy tắc thiếu / đổi nội dung / đổi mô hình.
        try {
            interestEmbeddingService.syncAll(model);
        } catch (RuntimeException e) {
            LOG.warn("User interest embedding sync failed: {}", e.getMessage());
        }
        return new SyncResult(pending.size(), embedded, false);
    }

    /** "Gốm sứ: Lọ sứ men lam cổ". Thiếu danh mục thì giữ nguyên tên; thiếu tên thì chỉ dùng danh mục. */
    static String embedName(String categoryName, String name) {
        String c = StringUtils.trimToEmpty(categoryName);
        String n = StringUtils.trimToEmpty(name);
        if (c.isEmpty()) {
            return n;
        }
        if (n.isEmpty()) {
            return c;
        }
        return c + ": " + n;
    }

    /**
     * SHA-256 (hex) của tên + "\n" + thương hiệu + "\n" + mô tả. Với sản phẩm, tên là tên đã có tiền tố danh mục
     * ({@link #embedName}); vector sở thích dùng lại hàm này với tên = các danh mục đã chọn.
     */
    static String sourceHash(String name, String brand, String description) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((name + "\n" + brand + "\n" + description).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
