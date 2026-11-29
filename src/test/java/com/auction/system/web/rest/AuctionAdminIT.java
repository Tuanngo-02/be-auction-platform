package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Integration tests for Auction Admin APIs (TASK-008). */
@AutoConfigureMockMvc
@IntegrationTest
class AuctionAdminIT {

    private static final String ADMIN_LOGIN = "auction_admin_it";
    private static final String SELLER_LOGIN = "seller_admin_it";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductImageRepository productImageRepository;

    @Autowired
    private ImageAnalysisRepository imageAnalysisRepository;

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    private User seller;
    private Category category;

    @BeforeEach
    void initData() {
        createUser(ADMIN_LOGIN);
        seller = createUser(SELLER_LOGIN);
        category = new Category();
        category.setCategoryName("Danh mục admin IT " + RandomStringUtils.insecure().nextAlphanumeric(6));
        category = categoryRepository.saveAndFlush(category);
    }

    private User createUser(String login) {
        User user = new User();
        user.setLogin(login);
        user.setEmail(login + "@example.com");
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setFullName(login);
        user.setLangKey("vi");
        return userRepository.saveAndFlush(user);
    }

    private Product createProduct(String status, boolean analyzed) {
        Product p = new Product();
        p.setSellerId(seller.getId());
        p.setCategoryId(category.getId());
        p.setProductInformation("Sản phẩm kiểm duyệt IT " + RandomStringUtils.insecure().nextAlphanumeric(5));
        p.setCondition("NEW");
        p.setApprovalStatus(status);
        p.setCreatedAt(Instant.now());
        p = productRepository.saveAndFlush(p);
        ProductImage img = new ProductImage();
        img.setProductId(p.getId());
        img.setImageUrl("https://placehold.co/10x10");
        img = productImageRepository.saveAndFlush(img);
        if (analyzed) {
            ImageAnalysis a = new ImageAnalysis();
            a.setImageId(img.getId());
            a.setIsAiGenerated(false);
            a.setAnalyzedAt(Instant.now());
            imageAnalysisRepository.saveAndFlush(a);
        }
        return p;
    }

    private Auction createAuction(Product p, String status) {
        Auction a = new Auction();
        a.setProductId(p.getId());
        a.setStartingPrice(new BigDecimal("1000000"));
        a.setBidIncrement(new BigDecimal("100000"));
        a.setStartAt(Instant.now().plus(1, ChronoUnit.DAYS));
        a.setEndAt(Instant.now().plus(2, ChronoUnit.DAYS));
        a.setStatus(status);
        return auctionRepository.saveAndFlush(a);
    }

    private String json(String s) {
        return s;
    }

    @Test
    @Transactional
    @WithMockUser(username = ADMIN_LOGIN, authorities = "ROLE_AUCTION_ADMIN")
    void approveAndRejectProduct() throws Exception {
        Product pending = createProduct("PENDING", true);
        mockMvc
            .perform(get("/api/admin/auction/products").param("size", "100"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].productId", hasItem(pending.getId().intValue())));

        mockMvc
            .perform(
                patch("/api/admin/auction/products/{id}/moderation", pending.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"decision\":\"APPROVE\"}"))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.approvalStatus").value("APPROVED"));

        mockMvc
            .perform(
                patch("/api/admin/auction/products/{id}/moderation", pending.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"decision\":\"REJECT\",\"reason\":\"Ảnh không rõ nét\"}"))
            )
            .andExpect(status().isBadRequest());

        Product other = createProduct("PENDING", true);
        mockMvc
            .perform(
                patch("/api/admin/auction/products/{id}/moderation", other.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"decision\":\"REJECT\"}"))
            )
            .andExpect(status().isBadRequest());

        assertThat(notificationRepository.findAll()).anyMatch(n -> seller.getId().equals(n.getRecipientId()));
    }

    @Test
    @Transactional
    @WithMockUser(username = ADMIN_LOGIN, authorities = "ROLE_AUCTION_ADMIN")
    void productWithoutAiAnalysisCannotBeModerated() throws Exception {
        Product pending = createProduct("PENDING", false);
        mockMvc
            .perform(
                patch("/api/admin/auction/products/{id}/moderation", pending.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"decision\":\"APPROVE\"}"))
            )
            .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    @WithMockUser(username = ADMIN_LOGIN, authorities = "ROLE_AUCTION_ADMIN")
    void approveAuctionThenPauseResumeCancelWithReasonsInHistory() throws Exception {
        Auction auction = createAuction(createProduct("APPROVED", true), "PENDING_REVIEW");

        mockMvc
            .perform(
                patch("/api/admin/auction/auctions/{id}/moderation", auction.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"decision\":\"APPROVE\"}"))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("SCHEDULED"));

        // SCHEDULED cannot be paused
        mockMvc
            .perform(
                patch("/api/admin/auction/auctions/{id}/pause", auction.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"reason\":\"Nghi ngờ đôn giá\"}"))
            )
            .andExpect(status().isBadRequest());

        Auction running = auctionRepository.findById(auction.getId()).orElseThrow();
        running.setStatus("ACTIVE");
        auctionRepository.saveAndFlush(running);

        mockMvc
            .perform(
                patch("/api/admin/auction/auctions/{id}/pause", auction.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"reason\":\"Nghi ngờ đôn giá\"}"))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("PAUSED"));

        String newEnd = Instant.now().plus(3, ChronoUnit.DAYS).toString();
        mockMvc
            .perform(
                patch("/api/admin/auction/auctions/{id}/resume", auction.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"reason\":\"Đã xác minh hợp lệ\",\"newEndAt\":\"" + newEnd + "\"}"))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        mockMvc
            .perform(
                patch("/api/admin/auction/auctions/{id}/cancel", auction.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json("{\"reason\":\"Phát hiện gian lận đã xác minh\"}"))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        mockMvc
            .perform(get("/api/admin/auction/auctions/{id}", auction.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.moderationHistory[*].reason", hasItem("Nghi ngờ đôn giá")))
            .andExpect(jsonPath("$.data.moderationHistory[*].actionType", hasItem("CANCEL")));

        mockMvc
            .perform(
                get("/api/admin/auction/moderation-history").param("targetType", "AUCTION").param("targetId", auction.getId().toString())
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].reason", hasItem("Phát hiện gian lận đã xác minh")));
    }

    @Test
    @Transactional
    @WithMockUser(username = ADMIN_LOGIN, authorities = "ROLE_AUCTION_ADMIN")
    void supplementRequestMovesProductToWaitingSupplement() throws Exception {
        Product pending = createProduct("PENDING", true);
        mockMvc
            .perform(
                post("/api/admin/auction/supplement-requests")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json("{\"targetType\":\"PRODUCT\",\"targetId\":" + pending.getId() + ",\"content\":\"Bổ sung ảnh số serial\"}")
                    )
            )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.approvalStatus").value("WAITING_SUPPLEMENT"));
        assertThat(productRepository.findById(pending.getId()).orElseThrow().getApprovalStatus()).isEqualTo("WAITING_SUPPLEMENT");
    }

    @Test
    @Transactional
    @WithMockUser(username = ADMIN_LOGIN, authorities = "ROLE_AUCTION_ADMIN")
    void statisticsRequiresDateRange() throws Exception {
        mockMvc.perform(get("/api/admin/auction/statistics")).andExpect(status().isBadRequest());
        mockMvc
            .perform(get("/api/admin/auction/statistics").param("fromDate", "2026-11-01").param("toDate", "2026-11-30"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.auctionsByDay.length()").value(30));
        mockMvc.perform(get("/api/admin/auction/overview")).andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/auction/fraud-alerts")).andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/auction/reports")).andExpect(status().isOk());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_LOGIN, authorities = "ROLE_SELLER")
    void sellerIsForbidden() throws Exception {
        mockMvc.perform(get("/api/admin/auction/products")).andExpect(status().isForbidden());
    }
}
