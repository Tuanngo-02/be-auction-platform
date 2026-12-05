package com.auction.system.repository;

import static com.auction.system.repository.PopularitySeed.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.PopularityRepository.HotAuctionScore;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Kiểm tra query xếp hạng "Phiên hot" (Task 1). Dữ liệu xem {@link PopularitySeed}. */
@IntegrationTest
@Transactional
class PopularityRepositoryIT {

    private static final double W_BIDDER = 1;
    private static final double W_PRICE = 1;
    private static final double W_TIME = 4;

    @Autowired
    private PopularityRepository popularityRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Instant now;

    @BeforeEach
    void seed() {
        now = new PopularitySeed(jdbcTemplate, Instant.now()).isolateFromExistingAuctions().seedAll().now();
    }

    private List<HotAuctionScore> rank(Long categoryId, int limit) {
        return popularityRepository.findHotAuctions(now, W_BIDDER, W_PRICE, W_TIME, categoryId, limit);
    }

    @Test
    void categoryModeRanksExampleAuctionsBDACE() {
        List<HotAuctionScore> result = rank(CAT_X, 10);

        // F (PAUSED) và G (ACTIVE nhưng đã quá giờ) bị loại.
        assertThat(result).extracting(HotAuctionScore::auctionId).containsExactly(B, D, A, C, E);
        assertThat(result).extracting(HotAuctionScore::hotScore).containsExactly(5.0, 4.0, 3.0, 2.0, 1.0);
        assertThat(result).allSatisfy(r -> assertThat(r.categoryId()).isEqualTo(CAT_X));

        Map<Long, HotAuctionScore> byId = result.stream().collect(Collectors.toMap(HotAuctionScore::auctionId, Function.identity()));
        // B chưa có bid hợp lệ: hoạt động thấp nhất, giá = giá khởi điểm 5tr (rẻ nhất); bid lỗi 20tr bị bỏ qua.
        assertThat(byId.get(B).activityRank()).isZero();
        assertThat(byId.get(B).priceRank()).isEqualTo(1.0);
        assertThat(byId.get(B).timeRank()).isEqualTo(1.0);
        assertThat(byId.get(E).activityRank()).isEqualTo(1.0);
        assertThat(byId.get(E).priceRank()).isZero();
        assertThat(byId.get(A).activityRank()).isEqualTo(0.5);
    }

    @Test
    void limitKeepsTopEntries() {
        assertThat(rank(CAT_X, 2)).extracting(HotAuctionScore::auctionId).containsExactly(B, D);
    }

    @Test
    void weightsChangeTheOrder() {
        // Chỉ xét hoạt động: E (5) > C (4) > A (3) > D (2) > B (0).
        List<HotAuctionScore> result = popularityRepository.findHotAuctions(now, 1, 0, 0, CAT_X, 10);
        assertThat(result).extracting(HotAuctionScore::auctionId).containsExactly(E, C, A, D, B);
    }

    @Test
    void categoryWithoutFinishedAuctionsGetsNeutralPriceRank() {
        List<HotAuctionScore> result = rank(CAT_Y, 10);
        assertThat(result).extracting(HotAuctionScore::auctionId).containsExactly(Y1, Y2);
        assertThat(result).allSatisfy(r -> assertThat(r.priceRank()).isEqualTo(0.5));
        // Y1 có bid và kết thúc sớm hơn: 1 + 0.5 + 4 = 5.5; Y2: 0 + 0.5 + 0 = 0.5.
        assertThat(result.get(0).hotScore()).isCloseTo(5.5, within(1e-9));
        assertThat(result.get(1).hotScore()).isCloseTo(0.5, within(1e-9));
    }

    @Test
    void categoryWithSingleAuctionIsStillReturned() {
        List<HotAuctionScore> result = rank(CAT_Z, 10);
        assertThat(result).extracting(HotAuctionScore::auctionId).containsExactly(Z1);
        HotAuctionScore z = result.get(0);
        assertThat(z.activityRank()).isZero();
        assertThat(z.timeRank()).isZero();
        assertThat(z.priceRank()).isEqualTo(0.5);
    }

    @Test
    void globalModeRanksAcrossCategoriesAndSkipsInactive() {
        List<HotAuctionScore> result = rank(null, 50);
        assertThat(result).extracting(HotAuctionScore::auctionId).containsExactlyInAnyOrder(A, B, C, D, E, Y1, Y2, Z1);
        assertThat(result)
            .extracting(HotAuctionScore::hotScore)
            .isSortedAccordingTo((x, y) -> Double.compare(y, x));
        // B kết thúc sớm nhất toàn sàn và rẻ nhất so với trung vị → đứng đầu.
        assertThat(result.get(0).auctionId()).isEqualTo(B);
        assertThat(popularityRepository.findActiveCategoryIds(now)).contains(CAT_X, CAT_Y, CAT_Z);
    }
}
