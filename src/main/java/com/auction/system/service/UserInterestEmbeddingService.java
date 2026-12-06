package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.config.RecommendationAsyncConfiguration;
import com.auction.system.domain.Category;
import com.auction.system.domain.UserInterestEmbedding;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository.EmbeddingStateProjection;
import com.auction.system.service.AiRecommendClient.EmbedItem;
import com.auction.system.service.dto.InterestsDTO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Sinh vector sở thích người dùng qua {@code POST /embed} của ai-recommend-service:
 * name = tên các danh mục đã chọn ("Đồng hồ, Trang sức"), description = từ khóa.
 * Lỗi chỉ ghi log; lượt đồng bộ định kỳ ({@link ProductEmbeddingSyncService}) sẽ làm lại.
 */
@Service
public class UserInterestEmbeddingService {

    private static final Logger LOG = LoggerFactory.getLogger(UserInterestEmbeddingService.class);

    /** Phát ra sau khi người dùng lưu / bỏ qua sở thích. */
    public record InterestsChangedEvent(Long userId) {}

    /** Văn bản sở thích của một người dùng (đã kèm hash). */
    record InterestText(Long userId, String name, String description, String hash) {}

    private final JdbcTemplate jdbc;
    private final CategoryRepository categoryRepository;
    private final UserInterestEmbeddingRepository embeddingRepository;
    private final AiRecommendClient client;
    private final ApplicationProperties.AiRecommend props;

    public UserInterestEmbeddingService(
        JdbcTemplate jdbc,
        CategoryRepository categoryRepository,
        UserInterestEmbeddingRepository embeddingRepository,
        AiRecommendClient client,
        ApplicationProperties applicationProperties
    ) {
        this.jdbc = jdbc;
        this.categoryRepository = categoryRepository;
        this.embeddingRepository = embeddingRepository;
        this.client = client;
        this.props = applicationProperties.getAiRecommend();
    }

    /**
     * Sinh vector sau khi giao dịch lưu sở thích đã commit, chạy nền trên {@code recommendationExecutor} để request không phải
     * chờ HTTP (/health, /embed). Không bọc transaction: gọi HTTP khi không giữ kết nối DB; các lệnh đọc/ghi repository tự chạy
     * trong transaction ngắn của riêng chúng (saveAll / deleteAllById).
     * Dịch vụ AI tắt / lỗi / executor đầy chỉ ghi log; job định kỳ sẽ làm lại.
     */
    @Async(RecommendationAsyncConfiguration.RECOMMENDATION_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onInterestsChanged(InterestsChangedEvent event) {
        if (!props.isEnabled()) {
            return;
        }
        try {
            client.currentModel().ifPresent(model -> syncUsers(model, List.of(event.userId())));
        } catch (RuntimeException e) {
            LOG.warn("Embedding interests of user {} failed: {}", event.userId(), e.getMessage());
        }
    }

    /** Đồng bộ toàn bộ người dùng đã chọn sở thích (gọi từ job định kỳ). Trả về số vector đã ghi. */
    public int syncAll(String model) {
        return syncUsers(model, null);
    }

    /**
     * Sinh lại vector cho người dùng thiếu vector, đổi nội dung (source_hash) hoặc đổi mô hình.
     *
     * Không chạy trong transaction bao ngoài: HTTP /embed không giữ kết nối DB.
     *
     * @param userIds null = mọi người dùng có sở thích
     */
    int syncUsers(String model, List<Long> userIds) {
        Map<Long, String> categoryNames = categoryRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(Category::getId, c -> StringUtils.defaultString(c.getCategoryName())));
        List<InterestText> texts = new ArrayList<>();
        for (Map.Entry<Long, String> row : loadInterests(userIds).entrySet()) {
            buildText(row.getKey(), InterestsCodec.decode(row.getValue()), categoryNames).ifPresent(texts::add);
        }
        // Đồng bộ vài người dùng (sự kiện lưu sở thích): chỉ đọc trạng thái của họ, không nạp toàn bảng.
        List<EmbeddingStateProjection> stateRows =
            userIds == null
                ? embeddingRepository.findAllStates()
                : userIds.isEmpty()
                  ? List.of()
                  : embeddingRepository.findStatesByUserIds(userIds);
        Map<Long, EmbeddingStateProjection> states = stateRows
            .stream()
            .collect(Collectors.toMap(EmbeddingStateProjection::getUserId, Function.identity()));
        // Người dùng đã bỏ qua / không còn sở thích hợp lệ: không giữ vector cũ.
        Set<Long> withText = texts.stream().map(InterestText::userId).collect(Collectors.toSet());
        List<Long> stale = states
            .keySet()
            .stream()
            .filter(id -> !withText.contains(id) && (userIds == null || userIds.contains(id)))
            .toList();
        if (!stale.isEmpty()) {
            embeddingRepository.deleteAllById(stale);
        }

        List<InterestText> pending = texts
            .stream()
            .filter(t -> {
                EmbeddingStateProjection s = states.get(t.userId());
                return s == null || !Objects.equals(s.getSourceHash(), t.hash()) || !Objects.equals(s.getModel(), model);
            })
            .toList();

        int saved = 0;
        for (int from = 0; from < pending.size(); from += ProductEmbeddingSyncService.BATCH_SIZE) {
            List<InterestText> batch = pending.subList(from, Math.min(from + ProductEmbeddingSyncService.BATCH_SIZE, pending.size()));
            Map<Long, float[]> vectors = client.embed(
                batch
                    .stream()
                    .map(t -> new EmbedItem(t.userId(), t.name(), "", t.description()))
                    .toList()
            );
            if (vectors.isEmpty()) {
                LOG.warn("AI recommend /embed returned nothing for {} user interests, retry next run", batch.size());
                break;
            }
            Instant now = Instant.now();
            List<UserInterestEmbedding> rows = new ArrayList<>();
            for (InterestText t : batch) {
                float[] vector = vectors.get(t.userId());
                if (vector != null) {
                    rows.add(new UserInterestEmbedding(t.userId(), model, t.hash(), vector, now));
                }
            }
            embeddingRepository.saveAll(rows);
            saved += rows.size();
        }
        return saved;
    }

    /** Văn bản gửi /embed; rỗng nếu chưa chọn (SKIPPED / NULL) hoặc không còn danh mục hợp lệ. */
    static Optional<InterestText> buildText(Long userId, InterestsDTO interests, Map<Long, String> categoryNames) {
        if (!InterestsDTO.STATUS_DONE.equals(interests.getStatus())) {
            return Optional.empty();
        }
        String name = interests
            .getCategoryIds()
            .stream()
            .map(categoryNames::get)
            .filter(StringUtils::isNotBlank)
            .collect(Collectors.joining(", "));
        String description = StringUtils.trimToEmpty(interests.getKeywords());
        if (name.isEmpty() && description.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new InterestText(userId, name, description, ProductEmbeddingSyncService.sourceHash(name, "", description)));
    }

    private Map<Long, String> loadInterests(List<Long> userIds) {
        Map<Long, String> result = new HashMap<>();
        if (userIds == null) {
            jdbc.query("SELECT id, interests FROM jhi_user WHERE interests IS NOT NULL", rs -> {
                result.put(rs.getLong("id"), rs.getString("interests"));
            });
        } else {
            for (Long id : userIds) {
                jdbc.query(
                    "SELECT id, interests FROM jhi_user WHERE id = ? AND interests IS NOT NULL",
                    rs -> {
                        result.put(rs.getLong("id"), rs.getString("interests"));
                    },
                    id
                );
            }
        }
        return result;
    }
}
