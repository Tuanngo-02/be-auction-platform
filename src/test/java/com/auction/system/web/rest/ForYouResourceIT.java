package com.auction.system.web.rest;

import static com.auction.system.repository.PopularitySeed.*;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.ProductEmbedding;
import com.auction.system.domain.UserInterestEmbedding;
import com.auction.system.repository.PopularitySeed;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.repository.UserInterestEmbeddingRepository;
import com.auction.system.service.InterestsCodec;
import com.auction.system.service.ProductVectorCache;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** GET /api/recommendations/for-you: cần đăng nhập; nguồn HISTORY / INTERESTS / POPULAR. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class ForYouResourceIT {

    /** U3 chỉ bid phiên Y1 (và các phiên đã kết thúc) trong PopularitySeed. */
    private static final String LOGIN = "popularity_it_" + U3;
    private static final String MODEL = "test-model";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private RedissonClient redissonClient;

    @Autowired
    private ApplicationProperties applicationProperties;

    @Autowired
    private ProductEmbeddingRepository productEmbeddingRepository;

    @Autowired
    private UserInterestEmbeddingRepository interestEmbeddingRepository;

    @Autowired
    private ProductVectorCache vectorCache;

    private Instant now;

    @BeforeEach
    void seed() {
        redissonClient.getKeys().deleteByPattern("popularity:hot:*");
        now = new PopularitySeed(jdbcTemplate, Instant.now()).isolateFromExistingAuctions().seedAll().now();
    }

    @AfterEach
    void cleanUp() {
        productEmbeddingRepository.deleteAll();
        interestEmbeddingRepository.deleteAll();
        entityManager.flush();
        vectorCache.reload();
        applicationProperties.getAiRecommend().setEnabled(false);
        redissonClient.getKeys().deleteByPattern("popularity:hot:*");
    }

    @Test
    void anonymousGets401() throws Exception {
        mockMvc.perform(get("/api/recommendations/for-you")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(username = LOGIN, authorities = "ROLE_BIDDER")
    void noHistoryNoInterestsReturnsPopular() throws Exception {
        mockMvc
            .perform(get("/api/recommendations/for-you").param("limit", "3"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.source", is("POPULAR")))
            .andExpect(jsonPath("$.data.items", hasSize(3)))
            // Y1 (U3 đã bid) bị loại.
            .andExpect(jsonPath("$.data.items[*].auctionId", not(hasItem((int) Y1))));
    }

    @Test
    @WithMockUser(username = LOGIN, authorities = "ROLE_BIDDER")
    void historyRanksBySimilarityToViewedAuctions() throws Exception {
        enableWithVectors();
        jdbcTemplate.update(
            "INSERT INTO user_event (user_id, auction_id, event_type, created_at) VALUES (?, ?, 'VIEW', ?)",
            U3,
            A,
            LocalDateTime.ofInstant(now.minusSeconds(60), ZoneOffset.UTC)
        );

        // A: 1 + 0.05 (cùng danh mục X); C: 0.9 + 0.05; E: 0 + 0.05. Các phiên khác chưa có vector → bù bằng phiên hot.
        mockMvc
            .perform(get("/api/recommendations/for-you").param("limit", "3"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.source", is("HISTORY")))
            .andExpect(jsonPath("$.data.items[*].auctionId", contains((int) A, (int) C, (int) E)))
            .andExpect(jsonPath("$.data.items[0].score", is(1.05)));
    }

    @Test
    @WithMockUser(username = LOGIN, authorities = "ROLE_BIDDER")
    void interestsAreUsedWhenNoHistory() throws Exception {
        enableWithVectors();
        jdbcTemplate.update("UPDATE jhi_user SET interests = ? WHERE id = ?", InterestsCodec.encodeDone(List.of(CAT_X), null, now), U3);
        interestEmbeddingRepository.save(new UserInterestEmbedding(U3, MODEL, "h", new float[] { 0f, 1f, 0f }, now));
        entityManager.flush();
        entityManager.clear();

        // E: 1 + 0.05; C: 0.43589 + 0.05; A: 0 + 0.05.
        mockMvc
            .perform(get("/api/recommendations/for-you").param("limit", "3"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.source", is("INTERESTS")))
            .andExpect(jsonPath("$.data.items[*].auctionId", contains((int) E, (int) C, (int) A)));
    }

    private void enableWithVectors() {
        productEmbeddingRepository.saveAll(
            List.of(
                new ProductEmbedding(productOf(A), MODEL, "h", new float[] { 1f, 0f, 0f }, now),
                new ProductEmbedding(productOf(C), MODEL, "h", new float[] { 0.9f, 0.43589f, 0f }, now),
                new ProductEmbedding(productOf(E), MODEL, "h", new float[] { 0f, 1f, 0f }, now)
            )
        );
        entityManager.flush();
        vectorCache.reload();
        applicationProperties.getAiRecommend().setEnabled(true);
    }

    private Long productOf(long auctionId) {
        return jdbcTemplate.queryForObject("SELECT product_id FROM auction WHERE id = ?", Long.class, auctionId);
    }
}
