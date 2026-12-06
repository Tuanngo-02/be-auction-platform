package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.repository.CategoryAffinityRepository;
import com.auction.system.repository.CategoryAffinityRepository.CategoryPair;
import com.auction.system.service.CategoryAffinityConfigService.CategoryAffinityConfig;
import com.auction.system.service.CategoryAffinityService.ExploreCategory;
import com.auction.system.service.CategoryAffinityService.RelatedCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

@ExtendWith(MockitoExtension.class)
class CategoryAffinityServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final long WATCH = 1L;
    private static final long CAMERA = 2L;
    private static final long JEWEL = 3L;
    private static final long CERAMIC = 4L;
    private static final long PAINTING = 5L;

    @Mock
    private CategoryAffinityRepository repository;

    @Mock
    private CategoryAffinityConfigService configService;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RBucket<Object> bucket;

    private CategoryAffinityService service;

    @BeforeEach
    void setUp() {
        service = new CategoryAffinityService(repository, configService, redissonClient);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(configService.getConfig()).thenReturn(CategoryAffinityConfig.defaults());
        lenient()
            .when(redissonClient.getBucket(anyString(), eq(StringCodec.INSTANCE)))
            .thenReturn(bucket);
        lenient()
            .when(repository.findCategoryNames())
            .thenReturn(Map.of(WATCH, "Đồng hồ", CAMERA, "Máy ảnh", JEWEL, "Trang sức", CERAMIC, "Gốm sứ", PAINTING, "Tranh"));
        // Đồng hồ ↔ Máy ảnh 0.67, Đồng hồ ↔ Trang sức 0.33, Đồng hồ ↔ Gốm sứ 0.2 (bị cắt vì top_related = 2),
        // Máy ảnh ↔ Tranh 0.04 (dưới min_similarity 0.05).
        lenient()
            .when(repository.findPairs(any(), anyInt()))
            .thenReturn(
                List.of(
                    pair(WATCH, CAMERA, 4, 0.6667),
                    pair(WATCH, JEWEL, 3, 0.3333),
                    pair(WATCH, CERAMIC, 3, 0.2),
                    pair(CAMERA, WATCH, 4, 0.6667),
                    pair(CAMERA, PAINTING, 3, 0.04),
                    pair(JEWEL, WATCH, 3, 0.3333),
                    pair(CERAMIC, WATCH, 3, 0.2)
                )
            );
    }

    private static CategoryPair pair(long a, long b, long co, double sim) {
        return new CategoryPair(a, b, co, 6, 4, sim);
    }

    @Test
    void relatedKeepsTopTwoAboveMinSimilarity() {
        service.refresh();

        assertThat(service.relatedOf(WATCH)).extracting(RelatedCategory::categoryId).containsExactly(CAMERA, JEWEL);
        assertThat(service.relatedOf(WATCH).get(0).categoryName()).isEqualTo("Máy ảnh");
        assertThat(service.relatedOf(WATCH).get(0).coUsers()).isEqualTo(4);
        assertThat(service.relatedOf(CAMERA)).extracting(RelatedCategory::categoryId).containsExactly(WATCH);
        assertThat(service.relatedOf(PAINTING)).isEmpty();
        verify(repository).findPairs(NOW.minus(Duration.ofDays(90)), 3);
    }

    @Test
    void watchLoverExploresCameraFirst() {
        List<ExploreCategory> explore = service.exploreCategories(Map.of(WATCH, 1.0));

        assertThat(explore).extracting(ExploreCategory::categoryId).containsExactly(CAMERA, JEWEL);
        assertThat(explore.get(0).score()).isEqualTo(0.6667);
        assertThat(explore.get(0).fromCategoryId()).isEqualTo(WATCH);
        assertThat(explore.get(0).fromCategoryName()).isEqualTo("Đồng hồ");
    }

    @Test
    void likedCategoryIsNotSuggestedForExploration() {
        // Đã thích cả Đồng hồ lẫn Máy ảnh (pref ≥ 0.2): không đề xuất Máy ảnh; Máy ảnh cũng gợi ý ngược về Đồng hồ nhưng Đồng hồ đã thích.
        List<ExploreCategory> explore = service.exploreCategories(Map.of(WATCH, 0.7, CAMERA, 0.3));

        assertThat(explore).extracting(ExploreCategory::categoryId).containsExactly(JEWEL);
        assertThat(explore.get(0).score()).isCloseTo(0.7 * 0.3333, org.assertj.core.data.Offset.offset(0.0001));
    }

    @Test
    void lightlyLikedCategoryCanStillBeExplored() {
        // Máy ảnh mới chỉ 0.1 (< 0.2): vẫn được đề xuất.
        List<ExploreCategory> explore = service.exploreCategories(Map.of(WATCH, 0.9, CAMERA, 0.1));

        assertThat(explore).extracting(ExploreCategory::categoryId).containsExactly(CAMERA, JEWEL);
    }

    @Test
    void noLinksMeansNothingToExplore() {
        when(repository.findPairs(any(), anyInt())).thenReturn(List.of());

        assertThat(service.exploreCategories(Map.of(WATCH, 1.0))).isEmpty();
        assertThat(service.exploreCategories(Map.of())).isEmpty();
    }

    @Test
    void refreshWritesRedisAndCacheIsReusedAfterRestart() {
        service.refresh();
        ArgumentCaptor<Object> json = ArgumentCaptor.forClass(Object.class);
        verify(bucket).set(json.capture(), eq(CategoryAffinityService.CACHE_TTL));

        // Instance mới (RAM trống) đọc lại từ Redis, không chạy query.
        CategoryAffinityRepository freshRepository = mock(CategoryAffinityRepository.class);
        CategoryAffinityService fresh = new CategoryAffinityService(freshRepository, configService, redissonClient);
        when(bucket.get()).thenReturn(json.getValue());

        assertThat(fresh.relatedOf(WATCH)).extracting(RelatedCategory::categoryId).containsExactly(CAMERA, JEWEL);
        verifyNoInteractions(freshRepository);
    }

    @Test
    void refreshSurvivesQueryError() {
        when(repository.findPairs(any(), anyInt())).thenThrow(new IllegalStateException("db down"));

        assertThat(service.refresh()).containsEntry("error", "db down");
    }
}
