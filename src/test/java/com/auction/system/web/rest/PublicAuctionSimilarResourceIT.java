package com.auction.system.web.rest;

import static com.auction.system.repository.PopularitySeed.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.ProductEmbedding;
import com.auction.system.repository.PopularitySeed;
import com.auction.system.repository.ProductEmbeddingRepository;
import com.auction.system.service.SimilarAuctionService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** GET /api/auctions/{id}/similar: công khai, không cần token. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class PublicAuctionSimilarResourceIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ApplicationProperties applicationProperties;

    @Autowired
    private ProductEmbeddingRepository embeddingRepository;

    @Autowired
    private SimilarAuctionService similarAuctionService;

    @BeforeEach
    void seed() {
        new PopularitySeed(jdbcTemplate, Instant.now()).isolateFromExistingAuctions().seedAll();
    }

    @AfterEach
    void disableAiRecommend() {
        applicationProperties.getAiRecommend().setEnabled(false);
    }

    @Test
    void fallbackReturnsHotAuctionsOfSameCategoryWithoutAuth() throws Exception {
        // ai-recommend tắt (mặc định): phiên ACTIVE cùng danh mục X theo hot_score, bỏ chính phiên A, F (PAUSED), G (hết giờ).
        mockMvc
            .perform(get("/api/auctions/{id}/similar", A))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data", hasSize(4)))
            .andExpect(jsonPath("$.data[*].auctionId", contains((int) B, (int) D, (int) C, (int) E)))
            .andExpect(jsonPath("$.data[*].similarityMode", everyItem(is("FALLBACK"))))
            .andExpect(jsonPath("$.data[0].productTitle").exists())
            .andExpect(jsonPath("$.data[0].score").isNumber());
    }

    @Test
    void limitCutsResult() throws Exception {
        mockMvc
            .perform(get("/api/auctions/{id}/similar", A).param("limit", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].auctionId", contains((int) B, (int) D)));
    }

    @Test
    void unknownAuctionReturns404() throws Exception {
        mockMvc.perform(get("/api/auctions/{id}/similar", 987_654_321L)).andExpect(status().isNotFound());
    }

    @Test
    void contentModeRanksByStoredVectorsAndExcludesNonActive() throws Exception {
        Instant now = Instant.now();
        // Vector lưu thật vào product_embedding (kiểm tra luôn ánh xạ REAL[]).
        embeddingRepository.saveAll(
            List.of(
                new ProductEmbedding(productOf(A), "test-model", "h", new float[] { 1f, 0f, 0f }, now),
                new ProductEmbedding(productOf(C), "test-model", "h", new float[] { 0.9f, 0.43589f, 0f }, now),
                new ProductEmbedding(productOf(E), "test-model", "h", new float[] { 0f, 1f, 0f }, now),
                new ProductEmbedding(productOf(F_PAUSED), "test-model", "h", new float[] { 1f, 0f, 0f }, now),
                new ProductEmbedding(productOf(G_EXPIRED), "test-model", "h", new float[] { 1f, 0f, 0f }, now)
            )
        );
        entityManager.flush();
        entityManager.clear();

        ProductEmbedding stored = embeddingRepository.findById(productOf(C)).orElseThrow();
        assertThat(stored.getEmbedding()).containsExactly(0.9f, 0.43589f, 0f);

        applicationProperties.getAiRecommend().setEnabled(true);
        similarAuctionService.reload();
        try {
            // content.weight.category = 0.05 (changelog 000024). C: 0.9 + 0.05 = 0.95; E: 0 + 0.05 = 0.05.
            // F (PAUSED), G (hết giờ), B/D (chưa có vector) bị loại.
            mockMvc
                .perform(get("/api/auctions/{id}/similar", A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].auctionId", contains((int) C, (int) E)))
                .andExpect(jsonPath("$.data[*].similarityMode", everyItem(is("CONTENT"))))
                .andExpect(jsonPath("$.data[0].score", is(0.95)))
                .andExpect(jsonPath("$.data[1].score", is(0.05)));
        } finally {
            embeddingRepository.deleteAll();
            similarAuctionService.reload();
        }
    }

    private Long productOf(long auctionId) {
        return jdbcTemplate.queryForObject("SELECT product_id FROM auction WHERE id = ?", Long.class, auctionId);
    }
}
