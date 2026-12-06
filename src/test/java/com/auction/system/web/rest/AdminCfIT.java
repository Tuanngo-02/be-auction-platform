package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.service.AlsoInterestedService;
import com.auction.system.service.CfConfigService;
import com.auction.system.service.CfConfigService.CfConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** /api/admin/cf/**: xem / sửa tham số "cũng quan tâm" và tính lại. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class AdminCfIT {

    private static final String CONFIG = "/api/admin/cf/config";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CfConfigService configService;

    @Autowired
    private AlsoInterestedService alsoInterestedService;

    @AfterEach
    void clearCache() {
        alsoInterestedService.evictAll();
    }

    private static String body(Object window, Object minUsers, Object top, Object minItems, Object lookback, Object maxPerUser) {
        return String.format(
            "{\"windowHours\":%s,\"minInteractions\":%s,\"topSize\":%s,\"minItemsToShow\":%s,\"lookbackDays\":%s,\"maxItemsPerUser\":%s}",
            window,
            minUsers,
            top,
            minItems,
            lookback,
            maxPerUser
        );
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void getConfigReturnsDefaultsFromChangelog() throws Exception {
        mockMvc
            .perform(get(CONFIG))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.windowHours").value(24))
            .andExpect(jsonPath("$.data.minInteractions").value(5))
            .andExpect(jsonPath("$.data.topSize").value(10))
            .andExpect(jsonPath("$.data.minItemsToShow").value(3))
            .andExpect(jsonPath("$.data.lookbackDays").value(30))
            .andExpect(jsonPath("$.data.maxItemsPerUser").value(50));
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SUPER_ADMIN")
    void updateConfigSavesAndWritesAudit() throws Exception {
        Integer auditBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class);

        mockMvc
            .perform(
                put(CONFIG)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body(48, 3, 8, 2, 14, 100))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.windowHours").value(48))
            .andExpect(jsonPath("$.data.minInteractions").value(3));

        assertThat(configService.getConfig()).isEqualTo(new CfConfig(48, 3, 8, 2, 14, 100));
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isEqualTo(auditBefore + 1);
        String action = jdbcTemplate.queryForObject("SELECT action FROM audit_log ORDER BY id DESC LIMIT 1", String.class);
        assertThat(action).contains("CF_CONFIG_UPDATE", "window 24->48", "minUsers 5->3");
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void rejectsInvalidValues() throws Exception {
        String[][] cases = {
            { body(0, 5, 10, 3, 30, 50), "error.invalidwindow" },
            { body(169, 5, 10, 3, 30, 50), "error.invalidwindow" },
            { body(24, 0, 10, 3, 30, 50), "error.invalidmininteractions" },
            { body(24, 5, 51, 3, 30, 50), "error.invalidtopsize" },
            { body(24, 5, 10, "null", 30, 50), "error.invalidminitems" },
            { body(24, 5, 10, 3, -1, 50), "error.invalidlookback" },
            { body(24, 5, 10, 3, 30, 0), "error.invalidmaxitems" },
        };
        for (String[] c : cases) {
            mockMvc
                .perform(put(CONFIG).contentType(MediaType.APPLICATION_JSON).content(c[0]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(c[1]));
        }
        assertThat(configService.getConfig()).isEqualTo(CfConfig.defaults());
    }

    @Test
    @WithMockUser(username = "admin", authorities = "ROLE_SYSTEM_ADMIN")
    void refreshReturnsSummary() throws Exception {
        mockMvc
            .perform(post("/api/admin/cf/refresh"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.refreshedAt").exists())
            .andExpect(jsonPath("$.data.auctionCount").exists());
    }

    @Test
    @WithMockUser(username = "bidder", authorities = "ROLE_BIDDER")
    void bidderIsForbidden() throws Exception {
        mockMvc.perform(get(CONFIG)).andExpect(status().isForbidden());
    }
}
