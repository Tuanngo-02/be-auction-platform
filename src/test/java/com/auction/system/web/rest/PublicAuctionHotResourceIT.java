package com.auction.system.web.rest;

import static com.auction.system.repository.PopularitySeed.*;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.PopularitySeed;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** GET /api/auctions/hot: công khai, không cần token (Task 2). */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
class PublicAuctionHotResourceIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RedissonClient redissonClient;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void seed() {
        clearCache();
        new PopularitySeed(jdbcTemplate, Instant.now()).isolateFromExistingAuctions().seedAll();
    }

    /** Dữ liệu test bị rollback nên cache tạo trong test cũng phải xóa. */
    @AfterEach
    void clearCache() {
        redissonClient.getKeys().deleteByPattern("popularity:hot:*");
    }

    @Test
    void categoryHotListIsPublicAndOrderedByScore() throws Exception {
        mockMvc
            .perform(get("/api/auctions/hot").param("categoryId", String.valueOf(CAT_X)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data", hasSize(5)))
            .andExpect(jsonPath("$.data[*].auctionId", contains((int) B, (int) D, (int) A, (int) C, (int) E)))
            .andExpect(jsonPath("$.data[*].rank", contains(1, 2, 3, 4, 5)))
            .andExpect(jsonPath("$.data[0].hotScore").value(5.0))
            .andExpect(jsonPath("$.data[0].currentPrice").value(5000000.0))
            .andExpect(jsonPath("$.data[0].categoryName").value("Popularity IT X"))
            .andExpect(jsonPath("$.data[0].status").value("ACTIVE"));
    }

    @Test
    void limitIsApplied() throws Exception {
        mockMvc
            .perform(get("/api/auctions/hot").param("categoryId", String.valueOf(CAT_X)).param("limit", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].auctionId", contains((int) B, (int) D)));
    }

    @Test
    void globalHotListUsesTopSizeByDefault() throws Exception {
        mockMvc
            .perform(get("/api/auctions/hot"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data", hasSize(8)))
            .andExpect(jsonPath("$.data[0].auctionId").value((int) B));
    }

    @Test
    void cachedListDropsAuctionsThatStoppedBeingActive() throws Exception {
        // Lần gọi đầu ghi cache; sau đó B bị tạm dừng → lần gọi sau (đọc cache) phải loại B.
        mockMvc.perform(get("/api/auctions/hot").param("categoryId", String.valueOf(CAT_X))).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE auction SET status = 'PAUSED' WHERE id = ?", B);
        entityManager.clear(); // bỏ bản Auction cũ trong persistence context của transaction test
        mockMvc
            .perform(get("/api/auctions/hot").param("categoryId", String.valueOf(CAT_X)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[*].auctionId", contains((int) D, (int) A, (int) C, (int) E)))
            .andExpect(jsonPath("$.data[*].rank", contains(1, 2, 3, 4)));
    }

    @Test
    void unknownCategoryReturnsEmptyList() throws Exception {
        mockMvc
            .perform(get("/api/auctions/hot").param("categoryId", "987654321"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data", hasSize(0)));
    }
}
