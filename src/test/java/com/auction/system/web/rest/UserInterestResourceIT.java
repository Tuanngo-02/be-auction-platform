package com.auction.system.web.rest;

import static com.auction.system.repository.PopularitySeed.*;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.PopularitySeed;
import com.auction.system.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Chọn sở thích lần đầu: GET /api/users/me (cờ), GET/PUT /api/users/me/interests, POST /api/users/me/interests/skip. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class UserInterestResourceIT {

    private static final String LOGIN = "popularity_it_" + U3;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void seed() {
        clearUserCache();
        new PopularitySeed(jdbcTemplate, Instant.now()).seedAll();
    }

    /** Dữ liệu test bị rollback nên bộ đệm người dùng cũng phải xóa. */
    @AfterEach
    void clearUserCache() {
        Objects.requireNonNull(cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE)).clear();
    }

    @Test
    @WithMockUser(username = LOGIN, authorities = "ROLE_BIDDER")
    void firstLoginShowsOnboardingUntilInterestsAreSaved() throws Exception {
        mockMvc
            .perform(get("/api/users/me"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.needsInterestOnboarding", is(true)))
            .andExpect(jsonPath("$.data.interests.status", nullValue()));

        mockMvc
            .perform(
                put("/api/users/me/interests")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"categoryIds\":[" + CAT_X + "," + CAT_Y + "],\"keywords\":\"đồng hồ cơ cổ\"}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("DONE")))
            .andExpect(jsonPath("$.data.categoryIds", contains((int) CAT_X, (int) CAT_Y)))
            .andExpect(jsonPath("$.data.keywords", is("đồng hồ cơ cổ")));
        entityManager.flush();
        entityManager.clear();

        mockMvc
            .perform(get("/api/users/me"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.needsInterestOnboarding", is(false)))
            .andExpect(jsonPath("$.data.interests.status", is("DONE")))
            .andExpect(jsonPath("$.data.interests.categoryIds", contains((int) CAT_X, (int) CAT_Y)));
        mockMvc
            .perform(get("/api/users/me/interests"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.keywords", is("đồng hồ cơ cổ")));
    }

    @Test
    @WithMockUser(username = LOGIN, authorities = "ROLE_BIDDER")
    void skipStopsOnboarding() throws Exception {
        mockMvc
            .perform(post("/api/users/me/interests/skip"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status", is("SKIPPED")));
        entityManager.flush();
        entityManager.clear();

        mockMvc
            .perform(get("/api/users/me"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.needsInterestOnboarding", is(false)))
            .andExpect(jsonPath("$.data.interests.status", is("SKIPPED")));
    }

    @Test
    @WithMockUser(username = LOGIN, authorities = "ROLE_BIDDER")
    void invalidInterestsReturn400() throws Exception {
        mockMvc
            .perform(put("/api/users/me/interests").contentType(MediaType.APPLICATION_JSON).content("{\"categoryIds\":[]}"))
            .andExpect(status().isBadRequest());
        mockMvc
            .perform(put("/api/users/me/interests").contentType(MediaType.APPLICATION_JSON).content("{\"categoryIds\":[987654321]}"))
            .andExpect(status().isBadRequest());
        mockMvc
            .perform(
                put("/api/users/me/interests")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"categoryIds\":[" + CAT_X + "],\"keywords\":\"" + "a".repeat(201) + "\"}")
            )
            .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/users/me")).andExpect(jsonPath("$.data.needsInterestOnboarding", is(true)));
    }

    @Test
    void anonymousGets401() throws Exception {
        mockMvc.perform(get("/api/users/me/interests")).andExpect(status().isUnauthorized());
        mockMvc
            .perform(put("/api/users/me/interests").contentType(MediaType.APPLICATION_JSON).content("{\"categoryIds\":[1]}"))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/users/me/interests/skip")).andExpect(status().isUnauthorized());
    }
}
