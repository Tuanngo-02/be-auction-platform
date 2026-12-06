package com.auction.system.web.rest;

import static com.auction.system.repository.CfSeed.*;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.CfSeed;
import com.auction.system.service.AlsoInterestedService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** GET /api/auctions/{id}/also-interested: công khai, không cần token. Dữ liệu xem {@link CfSeed}. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class PublicAlsoInterestedResourceIT {

    private static final String URL = "/api/auctions/{id}/also-interested";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AlsoInterestedService alsoInterestedService;

    @BeforeEach
    void seed() {
        alsoInterestedService.evictAll();
        CfSeed seed = new CfSeed(jdbcTemplate, Instant.now()).seedAll();
        // Thêm phiên thứ ba để A đủ 3 kết quả: u1–u3 xem G trong cửa sổ → sim(A, G) = 3 / (6 + 3 − 3) = 0.5.
        for (int i = 0; i < 3; i++) {
            seed.event(USERS[i], G, "VIEW", seed.t0().plus(2, ChronoUnit.HOURS));
        }
    }

    @AfterEach
    void clearCache() {
        alsoInterestedService.evictAll();
    }

    @Test
    void returnsRankedAuctionsWithoutAuth() throws Exception {
        mockMvc
            .perform(get(URL, A))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.available").value(true))
            .andExpect(jsonPath("$.data.interestedUsers").value(6))
            .andExpect(jsonPath("$.data.items[*].auctionId").value(contains((int) B, (int) G, (int) C)))
            .andExpect(jsonPath("$.data.items[0].score").value(closeTo(0.667, 0.001)))
            .andExpect(jsonPath("$.data.items[1].score").value(closeTo(0.5, 0.001)))
            .andExpect(jsonPath("$.data.items[2].score").value(closeTo(0.333, 0.001)))
            .andExpect(jsonPath("$.data.items[0].categoryName").value("CF IT"));
    }

    @Test
    void limitIsApplied() throws Exception {
        mockMvc
            .perform(get(URL, A).param("limit", "1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.available").value(true))
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].auctionId").value((int) B));
    }

    @Test
    void notAvailableForAuctionWithFewInterestedUsers() throws Exception {
        // n(B) = 4 < 5: mục bị ẩn, nhưng vẫn trả số người đã quan tâm.
        mockMvc
            .perform(get(URL, B))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.available").value(false))
            .andExpect(jsonPath("$.data.interestedUsers").value(4))
            .andExpect(jsonPath("$.data.items", hasSize(0)));
    }

    @Test
    void unknownAuctionIs404() throws Exception {
        mockMvc.perform(get(URL, 987_654_321L)).andExpect(status().isNotFound());
    }
}
