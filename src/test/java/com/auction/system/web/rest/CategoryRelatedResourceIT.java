package com.auction.system.web.rest;

import static com.auction.system.repository.CategoryAffinitySeed.*;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.CategoryAffinitySeed;
import com.auction.system.service.CategoryAffinityService;
import com.auction.system.service.ExploreMetricsService;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * GET /api/categories/{id}/related (công khai), /api/admin/cf/category-affinity (admin) và /api/admin/cf/explore-metrics.
 * Dữ liệu xem {@link CategoryAffinitySeed}.
 */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class CategoryRelatedResourceIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CategoryAffinityService categoryAffinityService;

    @Autowired
    private ExploreMetricsService exploreMetricsService;

    @BeforeEach
    void seed() {
        new CategoryAffinitySeed(jdbcTemplate, Instant.now()).seedAll();
        categoryAffinityService.refresh();
        exploreMetricsService.resetImpressions();
    }

    @AfterEach
    void clear() {
        categoryAffinityService.clear();
        exploreMetricsService.resetImpressions();
    }

    @Test
    void relatedIsPublic() throws Exception {
        mockMvc
            .perform(get("/api/categories/{id}/related", CAT_WATCH))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.categoryId").value(CAT_WATCH))
            .andExpect(jsonPath("$.data.categoryName", is("CF Đồng hồ")))
            .andExpect(jsonPath("$.data.related", hasSize(1)))
            .andExpect(jsonPath("$.data.related[0].categoryId").value(CAT_CAMERA))
            .andExpect(jsonPath("$.data.related[0].categoryName", is("CF Máy ảnh")))
            .andExpect(jsonPath("$.data.related[0].score", closeTo(0.667, 0.001)))
            .andExpect(jsonPath("$.data.related[0].coUsers", is(4)));
    }

    @Test
    void categoryWithoutLinksReturnsEmptyAndUnknownIs404() throws Exception {
        mockMvc
            .perform(get("/api/categories/{id}/related", CAT_CERAMIC))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.related", hasSize(0)));
        mockMvc.perform(get("/api/categories/{id}/related", 987_654_321L)).andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void adminSeesWholeAffinityTable() throws Exception {
        mockMvc
            .perform(get("/api/admin/cf/category-affinity"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.refreshedAt").exists())
            .andExpect(jsonPath("$.data.config.minCoUsers", is(3)))
            .andExpect(jsonPath("$.data.pairs[?(@.categoryA == " + CAT_WATCH + ")].categoryBName", hasItem("CF Máy ảnh")))
            .andExpect(jsonPath("$.data.pairs[?(@.categoryA == " + CAT_WATCH + ")].coUsers", hasItem(4)))
            .andExpect(jsonPath("$.data.pairs[?(@.categoryA == " + CAT_WATCH + ")].kept", hasItem(true)));
        mockMvc
            .perform(post("/api/admin/cf/category-affinity/refresh"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.pairCount").exists());
    }

    @Test
    @WithMockUser(username = "bidder", authorities = "ROLE_BIDDER")
    void bidderCannotUseAdminEndpoints() throws Exception {
        mockMvc.perform(get("/api/admin/cf/category-affinity")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/cf/category-affinity/refresh")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/cf/explore-metrics")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void exploreMetricsComputeClickRate() throws Exception {
        // 4 lượt hiển thị khám phá, 1 người bấm cùng phiên 3 lần trong ngày (tính 1) + 1 người khác → 2 lượt bấm.
        exploreMetricsService.recordImpressions(
            java.util.List.of(
                java.util.Map.of("reason", "EXPLORE"),
                java.util.Map.of("reason", "EXPLORE"),
                java.util.Map.of("reason", "EXPLORE"),
                java.util.Map.of("reason", "EXPLORE"),
                java.util.Map.of("reason", "PERSONAL")
            )
        );
        for (int i = 0; i < 3; i++) {
            jdbcTemplate.update(
                "INSERT INTO user_event (user_id, auction_id, event_type, ref) VALUES (?, ?, 'VIEW', 'foryou_explore')",
                USERS[0],
                CAMERA
            );
        }
        jdbcTemplate.update(
            "INSERT INTO user_event (user_id, auction_id, event_type, ref) VALUES (?, ?, 'VIEW', 'foryou_explore')",
            USERS[1],
            CAMERA
        );

        mockMvc
            .perform(get("/api/admin/cf/explore-metrics"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.EXPLORE.impressions", is(4)))
            .andExpect(jsonPath("$.data.EXPLORE.clicks", is(2)))
            .andExpect(jsonPath("$.data.EXPLORE.clickRate", is(0.5)))
            .andExpect(jsonPath("$.data.PERSONAL.impressions", is(1)))
            .andExpect(jsonPath("$.data.PERSONAL.clicks", is(0)))
            .andExpect(jsonPath("$.data.PERSONAL.clickRate", is(0.0)));
    }

    @Test
    void viewWithRefRecordsRefOnUserEvent() throws Exception {
        mockMvc.perform(get("/api/auctions/{id}", CAMERA).param("ref", "foryou_explore")).andExpect(status().isOk());
        mockMvc
            .perform(
                get("/api/auctions/{id}", CAMERA).header("Referer", "http://localhost:3000/auctions/" + CAMERA + "?ref=foryou_personal")
            )
            .andExpect(status().isOk());
        mockMvc.perform(get("/api/auctions/{id}", CAMERA).param("ref", "evil")).andExpect(status().isOk());

        java.util.List<String> refs = jdbcTemplate.queryForList(
            "SELECT ref FROM user_event WHERE auction_id = ? AND user_id IS NULL ORDER BY id DESC LIMIT 3",
            String.class,
            CAMERA
        );
        // Mới → cũ: ref lạ bị bỏ, Referer, tham số ?ref.
        org.assertj.core.api.Assertions.assertThat(refs).containsExactly(null, "foryou_personal", "foryou_explore");
    }
}
