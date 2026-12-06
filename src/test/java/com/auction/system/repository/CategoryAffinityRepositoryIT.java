package com.auction.system.repository;

import static com.auction.system.repository.CategoryAffinitySeed.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.CategoryAffinityRepository.CategoryPair;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Query liên kết danh mục trên Postgres thật. Dữ liệu xem {@link CategoryAffinitySeed}. */
@IntegrationTest
@Transactional
class CategoryAffinityRepositoryIT {

    private static final Set<Long> SEED_CATEGORIES = Set.of(CAT_WATCH, CAT_CAMERA, CAT_CERAMIC, CAT_PAINTING, CAT_JEWEL);

    @Autowired
    private CategoryAffinityRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Instant since;

    @BeforeEach
    void seed() {
        Instant now = new CategoryAffinitySeed(jdbcTemplate, Instant.now()).seedAll().now();
        since = now.minus(Duration.ofDays(90));
    }

    private List<CategoryPair> seedPairs(int minCoUsers) {
        return repository
            .findPairs(since, minCoUsers)
            .stream()
            .filter(p -> SEED_CATEGORIES.contains(p.categoryA()))
            .toList();
    }

    @Test
    void watchAndCameraJaccardIsTwoThirds() {
        List<CategoryPair> pairs = seedPairs(3);

        // Hai chiều Đồng hồ → Máy ảnh và Máy ảnh → Đồng hồ; phiên Đồng hồ đã kết thúc vẫn được tính.
        assertThat(pairs).hasSize(2);
        CategoryPair watchToCamera = pairs
            .stream()
            .filter(p -> p.categoryA() == CAT_WATCH)
            .findFirst()
            .orElseThrow();
        assertThat(watchToCamera.categoryB()).isEqualTo(CAT_CAMERA);
        assertThat(watchToCamera.coUsers()).isEqualTo(4);
        assertThat(watchToCamera.usersA()).isEqualTo(6);
        assertThat(watchToCamera.usersB()).isEqualTo(4);
        assertThat(watchToCamera.sim()).isCloseTo(0.667, within(0.001));
    }

    @Test
    void ceramicAndPaintingBelowMinCoUsersAndJewelryUnwatchIgnored() {
        List<CategoryPair> pairs = seedPairs(3);
        assertThat(pairs).noneMatch(p -> p.categoryA() == CAT_CERAMIC || p.categoryB() == CAT_CERAMIC);
        assertThat(pairs).noneMatch(p -> p.categoryA() == CAT_JEWEL || p.categoryB() == CAT_JEWEL);

        // Hạ ngưỡng xuống 2 thì cặp Gốm sứ – Tranh xuất hiện (sim = 2 / (2 + 2 − 2) = 1).
        List<CategoryPair> loose = seedPairs(2);
        assertThat(loose).anySatisfy(p -> {
            assertThat(p.categoryA()).isEqualTo(CAT_CERAMIC);
            assertThat(p.categoryB()).isEqualTo(CAT_PAINTING);
            assertThat(p.sim()).isEqualTo(1.0);
        });
        assertThat(loose).noneMatch(p -> p.categoryA() == CAT_JEWEL || p.categoryB() == CAT_JEWEL);
    }

    @Test
    void lookbackExcludesOldEvents() {
        assertThat(
            repository
                .findPairs(Instant.now(), 1)
                .stream()
                .filter(p -> SEED_CATEGORIES.contains(p.categoryA()))
        ).isEmpty();
    }

    @Test
    void categoryNamesAreLoaded() {
        assertThat(repository.findCategoryNames()).containsEntry(CAT_WATCH, "CF Đồng hồ");
    }
}
