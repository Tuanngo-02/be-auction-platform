package com.auction.system.web.rest;

import static com.auction.system.repository.PopularitySeed.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.PopularitySeed;
import com.auction.system.service.UserEventService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Ghi nhật ký hành vi user_event (Task 4). @Async chạy đồng bộ trong test (AsyncSyncConfiguration). */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class UserEventIT {

    private static final String BIDDER_LOGIN = "popularity_it_" + U1;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserEventService userEventService;

    @Autowired
    private EntityManager entityManager;

    private Instant now;

    @BeforeEach
    void seed() {
        now = new PopularitySeed(jdbcTemplate, Instant.now()).seedAll().now();
    }

    private List<Map<String, Object>> events(long auctionId) {
        return jdbcTemplate.queryForList("SELECT user_id, event_type FROM user_event WHERE auction_id = ? ORDER BY id", auctionId);
    }

    @Test
    void anonymousViewIsLoggedWithoutUser() throws Exception {
        mockMvc.perform(get("/api/auctions/" + A)).andExpect(status().isOk());
        List<Map<String, Object>> rows = events(A);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("event_type", "VIEW").containsEntry("user_id", null);
    }

    @Test
    void failedViewIsNotLogged() throws Exception {
        mockMvc.perform(get("/api/auctions/987654321")).andExpect(status().isNotFound());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_event WHERE auction_id = 987654321", Integer.class)).isZero();
    }

    @Test
    @WithMockUser(username = BIDDER_LOGIN, authorities = "ROLE_BIDDER")
    void watchAndUnwatchAreLoggedForCurrentUser() throws Exception {
        mockMvc.perform(get("/api/auctions/" + C)).andExpect(status().isOk());
        mockMvc.perform(post("/api/me/watchlist/" + C)).andExpect(status().isOk());
        entityManager.flush(); // đẩy bản ghi watchlist của JPA xuống DB trước khi đọc bằng SQL
        // Cột watchlist.created_at (changelog 20261206000018) tự nhận DEFAULT now() khi thêm yêu thích.
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM watchlist WHERE user_id = ? AND auction_id = ? AND created_at IS NOT NULL",
                Integer.class,
                U1,
                C
            )
        ).isEqualTo(1);
        mockMvc.perform(delete("/api/me/watchlist/" + C)).andExpect(status().is2xxSuccessful());

        List<Map<String, Object>> rows = events(C);
        assertThat(rows)
            .extracting(r -> r.get("event_type"))
            .containsExactly("VIEW", "WATCH", "UNWATCH");
        assertThat(rows).allSatisfy(r -> assertThat(((Number) r.get("user_id")).longValue()).isEqualTo(U1));
    }

    @Test
    void bidEventIsLoggedOnlyWhenAValidBidExists() {
        // A có bid hợp lệ của U1 (placed_at = now - 30 phút) → ghi đúng một lần dù gọi lặp.
        userEventService.recordBidIfPlaced(BIDDER_LOGIN, A, now.minusSeconds(3600));
        userEventService.recordBidIfPlaced(BIDDER_LOGIN, A, now.minusSeconds(3600));
        // B chỉ có bid không hợp lệ → không ghi.
        userEventService.recordBidIfPlaced(BIDDER_LOGIN, B, now.minusSeconds(3600));
        // Bid cũ hơn mốc thời gian → không ghi.
        userEventService.recordBidIfPlaced(BIDDER_LOGIN, D, now);

        assertThat(events(A))
            .extracting(r -> r.get("event_type"))
            .containsExactly("BID");
        assertThat(events(B)).isEmpty();
        assertThat(events(D)).isEmpty();
    }

    @Test
    void invalidInputIsIgnored() {
        userEventService.record(null, A, UserEventService.WATCH, now);
        userEventService.record(BIDDER_LOGIN, A, "UNKNOWN", now);
        userEventService.record(BIDDER_LOGIN, 987654321L, UserEventService.VIEW, now);
        assertThat(events(A)).isEmpty();
    }
}
