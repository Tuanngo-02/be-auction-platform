package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.Category;
import com.auction.system.domain.UserInterestEmbedding;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository.EmbeddingStateProjection;
import com.auction.system.service.AiRecommendClient.EmbedItem;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

@ExtendWith(MockitoExtension.class)
class UserInterestEmbeddingServiceTest {

    private static final String MODEL = "intfloat/multilingual-e5-small";
    private static final Instant NOW = Instant.parse("2026-12-06T04:35:00Z");

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private UserInterestEmbeddingRepository embeddingRepository;

    @Mock
    private AiRecommendClient client;

    private final ApplicationProperties properties = new ApplicationProperties();
    private UserInterestEmbeddingService service;

    @BeforeEach
    void setUp() {
        properties.getAiRecommend().setEnabled(true);
        service = new UserInterestEmbeddingService(jdbc, categoryRepository, embeddingRepository, client, properties);
        lenient()
            .when(categoryRepository.findAll())
            .thenReturn(List.of(category(1L, "Đồng hồ"), category(4L, "Trang sức")));
        lenient()
            .when(client.embed(anyList()))
            .thenAnswer(inv -> {
                Map<Long, float[]> out = new LinkedHashMap<>();
                for (EmbedItem item : (List<EmbedItem>) inv.getArgument(0)) {
                    out.put(item.id(), new float[] { 0.6f, 0.8f });
                }
                return out;
            });
    }

    @Test
    void buildTextUsesCategoryNamesAndKeywords() {
        var text = UserInterestEmbeddingService.buildText(
            7L,
            InterestsCodec.decode(InterestsCodec.encodeDone(List.of(1L, 4L), "đồng hồ cơ cổ", NOW)),
            Map.of(1L, "Đồng hồ", 4L, "Trang sức")
        ).orElseThrow();

        assertThat(text.name()).isEqualTo("Đồng hồ, Trang sức");
        assertThat(text.description()).isEqualTo("đồng hồ cơ cổ");
        assertThat(text.hash()).isEqualTo(ProductEmbeddingSyncService.sourceHash("Đồng hồ, Trang sức", "", "đồng hồ cơ cổ"));
        assertThat(
            UserInterestEmbeddingService.buildText(7L, InterestsCodec.decode(InterestsCodec.encodeSkipped(NOW)), Map.of())
        ).isEmpty();
    }

    @Test
    void reEmbedsOnlyNewChangedOrOtherModelUsers() {
        users(
            Map.of(
                1L,
                InterestsCodec.encodeDone(List.of(1L), null, NOW),
                2L,
                InterestsCodec.encodeDone(List.of(4L), "nhẫn", NOW),
                3L,
                InterestsCodec.encodeDone(List.of(1L, 4L), null, NOW),
                4L,
                InterestsCodec.encodeDone(List.of(4L), null, NOW)
            )
        );
        when(embeddingRepository.findAllStates()).thenReturn(
            List.of(
                state(2L, MODEL, ProductEmbeddingSyncService.sourceHash("Trang sức", "", "nhẫn")), // không đổi
                state(3L, MODEL, ProductEmbeddingSyncService.sourceHash("Đồng hồ", "", "")), // đã sửa sở thích
                state(4L, "old-model", ProductEmbeddingSyncService.sourceHash("Trang sức", "", "")) // đổi mô hình
            )
        );

        int saved = service.syncAll(MODEL);

        ArgumentCaptor<List<EmbedItem>> sent = ArgumentCaptor.forClass(List.class);
        verify(client).embed(sent.capture());
        assertThat(sent.getValue()).extracting(EmbedItem::id).containsExactlyInAnyOrder(1L, 3L, 4L);
        assertThat(saved).isEqualTo(3);
        ArgumentCaptor<List<UserInterestEmbedding>> rows = ArgumentCaptor.forClass(List.class);
        verify(embeddingRepository).saveAll(rows.capture());
        assertThat(rows.getValue()).extracting(UserInterestEmbedding::getModel).containsOnly(MODEL);
    }

    @Test
    void skippedUserLosesOldVector() {
        users(Map.of(5L, InterestsCodec.encodeSkipped(NOW)));
        when(embeddingRepository.findAllStates()).thenReturn(List.of(state(5L, MODEL, "old")));

        service.syncAll(MODEL);

        verify(embeddingRepository).deleteAllById(List.of(5L));
        verify(client, never()).embed(anyList());
    }

    @Test
    void eventEmbedsUserRightAfterSave() throws Exception {
        when(client.currentModel()).thenReturn(Optional.of(MODEL));
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            handler.processRow(row(9L, InterestsCodec.encodeDone(List.of(1L), "đồng hồ", NOW)));
            return null;
        })
            .when(jdbc)
            .query(contains("WHERE id = ?"), any(RowCallbackHandler.class), eq(9L));
        when(embeddingRepository.findStatesByUserIds(List.of(9L))).thenReturn(List.of());

        service.onInterestsChanged(new UserInterestEmbeddingService.InterestsChangedEvent(9L));

        ArgumentCaptor<List<UserInterestEmbedding>> rows = ArgumentCaptor.forClass(List.class);
        verify(embeddingRepository).saveAll(rows.capture());
        assertThat(rows.getValue()).extracting(UserInterestEmbedding::getUserId).containsExactly(9L);
        // Chỉ đọc trạng thái của người dùng này, không nạp toàn bảng.
        verify(embeddingRepository, never()).findAllStates();
    }

    @Test
    void eventIsIgnoredWhenAiRecommendDisabled() {
        properties.getAiRecommend().setEnabled(false);

        service.onInterestsChanged(new UserInterestEmbeddingService.InterestsChangedEvent(9L));

        verifyNoInteractions(client, embeddingRepository, jdbc);
    }

    private void users(Map<Long, String> rows) {
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            for (Map.Entry<Long, String> e : rows.entrySet()) {
                handler.processRow(row(e.getKey(), e.getValue()));
            }
            return null;
        })
            .when(jdbc)
            .query(contains("interests IS NOT NULL"), any(RowCallbackHandler.class));
    }

    private static ResultSet row(long id, String interests) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(id);
        when(rs.getString("interests")).thenReturn(interests);
        return rs;
    }

    private static Category category(long id, String name) {
        Category c = new Category();
        c.setId(id);
        c.setCategoryName(name);
        return c;
    }

    private static EmbeddingStateProjection state(long userId, String model, String hash) {
        return new EmbeddingStateProjection() {
            @Override
            public Long getUserId() {
                return userId;
            }

            @Override
            public String getModel() {
                return model;
            }

            @Override
            public String getSourceHash() {
                return hash;
            }
        };
    }
}
