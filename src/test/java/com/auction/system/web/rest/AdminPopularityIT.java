package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.service.PopularityConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** API admin chỉnh trọng số "Phiên hot" (Task 3). */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class AdminPopularityIT {

    private static final String CONFIG = "/api/admin/auction/popularity/config";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PopularityConfigService configService;

    @Autowired
    private RedissonClient redissonClient;

    @AfterEach
    void clearCache() {
        redissonClient.getKeys().deleteByPattern("popularity:hot:*");
    }

    private static String body(String bidder, String price, String time, String top) {
        return String.format("{\"weightBidder\":%s,\"weightPrice\":%s,\"weightTime\":%s,\"topSize\":%s}", bidder, price, time, top);
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void systemAdminReadsDefaultConfigFromLiquibase() throws Exception {
        mockMvc
            .perform(get(CONFIG))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.weightBidder").value(1.0))
            .andExpect(jsonPath("$.data.weightPrice").value(1.0))
            .andExpect(jsonPath("$.data.weightTime").value(4.0))
            .andExpect(jsonPath("$.data.topSize").value(10))
            .andExpect(jsonPath("$.data.maxTopSize").value(50));
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_AUCTION_ADMIN")
    void auctionAdminUpdatesWeightsAndAuditLogIsWritten() throws Exception {
        Integer auditBefore = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM audit_log WHERE action LIKE 'POPULARITY_CONFIG_UPDATE%'",
            Integer.class
        );

        mockMvc
            .perform(
                put(CONFIG)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body("2", "0.5", "3", "20"))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.weightBidder").value(2.0))
            .andExpect(jsonPath("$.data.weightPrice").value(0.5))
            .andExpect(jsonPath("$.data.weightTime").value(3.0))
            .andExpect(jsonPath("$.data.topSize").value(20));

        PopularityConfigService.PopularityConfig saved = configService.getConfig();
        assertThat(saved).isEqualTo(new PopularityConfigService.PopularityConfig(2, 0.5, 3, 20));
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT config_value FROM system_configuration WHERE config_key = 'popularity.weight.price'",
                String.class
            )
        ).isEqualTo("0.5");
        Integer auditAfter = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM audit_log WHERE action LIKE 'POPULARITY_CONFIG_UPDATE%'",
            Integer.class
        );
        assertThat(auditAfter).isEqualTo(auditBefore + 1);
        String action = jdbcTemplate.queryForObject(
            "SELECT action FROM audit_log WHERE action LIKE 'POPULARITY_CONFIG_UPDATE%' ORDER BY id DESC LIMIT 1",
            String.class
        );
        assertThat(action).contains("bidder 1->2", "price 1->0.5", "time 4->3", "top 10->20");
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void rejectsInvalidValues() throws Exception {
        String[][] cases = {
            { body("-1", "1", "4", "10"), "error.invalidweight" },
            { body("1", "-0.1", "4", "10"), "error.invalidweight" },
            { body("1", "1", "null", "10"), "error.invalidweight" },
            { body("1", "1", "4", "0"), "error.invalidtopsize" },
            { body("1", "1", "4", "51"), "error.invalidtopsize" },
            { body("1", "1", "4", "null"), "error.invalidtopsize" },
        };
        for (String[] c : cases) {
            mockMvc
                .perform(put(CONFIG).contentType(MediaType.APPLICATION_JSON).content(c[0]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(c[1]));
        }
        assertThat(configService.getConfig()).isEqualTo(PopularityConfigService.PopularityConfig.defaults());
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SUPER_ADMIN")
    void refreshRecomputesImmediately() throws Exception {
        mockMvc
            .perform(post("/api/admin/auction/popularity/refresh"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.refreshedAt").exists())
            .andExpect(jsonPath("$.data.globalSize").exists());
    }

    @Test
    @WithMockUser(username = "bidder_it", authorities = "ROLE_BIDDER")
    void bidderIsForbidden() throws Exception {
        mockMvc.perform(get(CONFIG)).andExpect(status().isForbidden());
        mockMvc
            .perform(
                put(CONFIG)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body("1", "1", "4", "10"))
            )
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/auction/popularity/refresh")).andExpect(status().isForbidden());
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mockMvc.perform(get(CONFIG)).andExpect(status().isUnauthorized());
    }
}
