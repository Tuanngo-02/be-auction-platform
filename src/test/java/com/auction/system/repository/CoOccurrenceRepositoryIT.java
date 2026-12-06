package com.auction.system.repository;

import static com.auction.system.repository.CfSeed.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.CoOccurrenceRepository.CoOccurrence;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Query đồng xuất hiện "Người xem phiên này cũng quan tâm" trên Postgres thật. Dữ liệu xem {@link CfSeed}. */
@IntegrationTest
@Transactional
class CoOccurrenceRepositoryIT {

    private static final long WINDOW_24H = Duration.ofHours(24).toSeconds();
    private static final Set<Long> SEED_AUCTIONS = Set.of(A, B, C, D, E, F_PAUSED, G, H, K);

    @Autowired
    private CoOccurrenceRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Instant since;

    @BeforeEach
    void seed() {
        Instant now = new CfSeed(jdbcTemplate, Instant.now()).seedAll().now();
        since = now.minus(Duration.ofDays(30));
    }

    private List<CoOccurrence> forA(int minInteractions) {
        return repository.findCoOccurrences(A, since, WINDOW_24H, minInteractions, 50);
    }

    @Test
    void jaccardOfAWithBAndC() {
        List<CoOccurrence> rows = forA(5);

        // Không có D (ngoài cửa sổ 24 giờ), E (UNWATCH không tính), F (PAUSED); khách không được đếm.
        assertThat(rows).extracting(CoOccurrence::otherAuctionId).containsExactly(B, C);
        CoOccurrence ab = rows.get(0);
        assertThat(ab.coUsers()).isEqualTo(4);
        assertThat(ab.interestedUsers()).isEqualTo(6);
        assertThat(ab.sim()).isCloseTo(0.667, within(0.001));
        CoOccurrence ac = rows.get(1);
        assertThat(ac.coUsers()).isEqualTo(2);
        assertThat(ac.sim()).isCloseTo(0.333, within(0.001));
    }

    @Test
    void minInteractionsAboveNOfAGivesNothing() {
        assertThat(forA(7)).isEmpty();
        assertThat(forA(6)).hasSize(2);
    }

    @Test
    void allAuctionsModeOnlyReturnsSourcesWithEnoughUsers() {
        List<CoOccurrence> rows = repository
            .findCoOccurrences(null, since, WINDOW_24H, 5, 50)
            .stream()
            .filter(r -> SEED_AUCTIONS.contains(r.auctionId()))
            .toList();

        // Chỉ A có n ≥ 5 (n(B) = 4, n(C) = 2), và phiên không ACTIVE không xuất hiện ở cả hai phía.
        assertThat(rows).extracting(CoOccurrence::auctionId).containsOnly(A);
        assertThat(rows).extracting(CoOccurrence::otherAuctionId).containsExactly(B, C);
    }

    @Test
    void singleAuctionQueryMatchesBatchQuery() {
        // Bản truy vấn một phiên (lọc người dùng từ đầu) phải cho đúng kết quả của job nền lọc theo phiên đó.
        for (int maxItems : new int[] { 1, 2, 50 }) {
            List<CoOccurrence> all = repository.findCoOccurrences(null, since, WINDOW_24H, 1, maxItems);
            for (Long id : SEED_AUCTIONS) {
                List<CoOccurrence> expected = all
                    .stream()
                    .filter(r -> r.auctionId().equals(id))
                    .toList();
                List<CoOccurrence> actual = repository.findCoOccurrences(id, since, WINDOW_24H, 1, maxItems);
                assertThat(actual).as("auction %d, maxItemsPerUser %d", id, maxItems).hasSameSizeAs(expected);
                for (int i = 0; i < expected.size(); i++) {
                    assertThat(actual.get(i).otherAuctionId()).isEqualTo(expected.get(i).otherAuctionId());
                    assertThat(actual.get(i).coUsers()).isEqualTo(expected.get(i).coUsers());
                    assertThat(actual.get(i).interestedUsers()).isEqualTo(expected.get(i).interestedUsers());
                    assertThat(actual.get(i).sim()).isCloseTo(expected.get(i).sim(), within(1e-9));
                }
            }
        }
    }

    @Test
    void auctionNoLongerActiveIsExcluded() {
        jdbcTemplate.update("UPDATE auction SET status = 'FINISHED' WHERE id = ?", B);

        assertThat(forA(5)).extracting(CoOccurrence::otherAuctionId).containsExactly(C);
    }

    @Test
    void maxItemsPerUserKeepsOnlyMostRecentAuctions() {
        // Mỗi người chỉ giữ 1 phiên gần nhất: không còn cặp nào, và A (xem sớm nhất) không còn đủ người.
        assertThat(repository.findCoOccurrences(A, since, WINDOW_24H, 1, 1)).isEmpty();
    }

    @Test
    void lookbackExcludesOldEvents() {
        assertThat(repository.findCoOccurrences(A, Instant.now(), WINDOW_24H, 1, 50)).isEmpty();
    }

    @Test
    void countInterestedUsersIgnoresGuestsAndUnwatch() {
        assertThat(repository.countInterestedUsers(A, since)).isEqualTo(6);
        assertThat(repository.countInterestedUsers(E, since)).isZero();
    }
}
