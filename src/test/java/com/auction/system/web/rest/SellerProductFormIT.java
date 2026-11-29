package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.Auction;
import com.auction.system.domain.Category;
import com.auction.system.domain.User;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.ProductInfoFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Form đăng tải sản phẩm mới (SEL-02): trường có cấu trúc, lưu nháp, phiên đấu giá tự động. */
@AutoConfigureMockMvc
@IntegrationTest
class SellerProductFormIT {

    private static final String SELLER = "seller_form_it";
    private static final String ADMIN = "auction_admin_form_it";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper om;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AuctionRepository auctionRepository;

    private Category category;

    @BeforeEach
    void initData() {
        createUser(SELLER);
        createUser(ADMIN);
        category = new Category();
        category.setCategoryName("Đồng hồ form IT " + RandomStringUtils.insecure().nextAlphanumeric(5));
        category = categoryRepository.saveAndFlush(category);
    }

    private void createUser(String login) {
        User u = new User();
        u.setLogin(login);
        u.setEmail(login + "@example.com");
        u.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        u.setActivated(true);
        u.setFullName(login);
        u.setLangKey("vi");
        userRepository.saveAndFlush(u);
    }

    private RequestPostProcessor seller() {
        return user(SELLER).authorities(() -> "ROLE_SELLER");
    }

    private RequestPostProcessor admin() {
        return user(ADMIN).authorities(() -> "ROLE_AUCTION_ADMIN");
    }

    private String body(boolean draft, String autoAuction) {
        return (
            "{\"productName\":\"Đồng hồ Patek Philippe Calatrava 5227R\",\"categoryId\":" +
            category.getId() +
            ",\"condition\":\"ANTIQUE\",\"brand\":\"Patek Philippe\",\"manufactureYear\":\"2022\",\"origin\":\"Thụy Sĩ\"," +
            "\"description\":\"Fullbox, sổ bảo hành, máy chạy chuẩn, mặt kính sapphire nguyên bản.\"," +
            "\"imageUrls\":[\"/api/files/patek-form.png\"],\"saveAsDraft\":" +
            draft +
            (autoAuction == null ? "" : ",\"autoAuction\":" + autoAuction) +
            "}"
        );
    }

    @Test
    void composeAndParseRoundTrip() {
        String info = ProductInfoFormat.compose("Tên SP", "Hãng", "2020", "Nhật", "Mô tả\ndòng 2");
        ProductInfoFormat.Parts parts = ProductInfoFormat.parse(info);
        assertThat(parts.name()).isEqualTo("Tên SP");
        assertThat(parts.brand()).isEqualTo("Hãng");
        assertThat(parts.manufactureYear()).isEqualTo("2020");
        assertThat(parts.origin()).isEqualTo("Nhật");
        assertThat(parts.description()).isEqualTo("Mô tả\ndòng 2");
        ProductInfoFormat.Parts legacy = ProductInfoFormat.parse("Sản phẩm cũ một dòng");
        assertThat(legacy.name()).isEqualTo("Sản phẩm cũ một dòng");
        assertThat(legacy.brand()).isNull();
    }

    @Test
    @Transactional
    void draftWithAutoAuctionIsSubmittedThenActivatedOnApproval() throws Exception {
        String auto =
            "{\"enabled\":true,\"auctionType\":\"ENGLISH\",\"startingPrice\":620000000,\"reservePrice\":700000000," +
            "\"bidIncrement\":10000000,\"durationHours\":48,\"startMode\":\"AFTER_APPROVAL\"}";
        String res = mockMvc
            .perform(post("/api/seller/products").with(seller()).contentType(MediaType.APPLICATION_JSON).content(body(true, auto)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.approvalStatus").value("DRAFT"))
            .andReturn()
            .getResponse()
            .getContentAsString();
        long productId = om.readTree(res).path("data").path("productId").asLong();

        mockMvc
            .perform(get("/api/seller/products/{id}", productId).with(seller()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.productName").value("Đồng hồ Patek Philippe Calatrava 5227R"))
            .andExpect(jsonPath("$.data.brand").value("Patek Philippe"))
            .andExpect(jsonPath("$.data.manufactureYear").value("2022"))
            .andExpect(jsonPath("$.data.origin").value("Thụy Sĩ"))
            .andExpect(jsonPath("$.data.condition").value("ANTIQUE"))
            .andExpect(jsonPath("$.data.canEdit").value(true))
            .andExpect(jsonPath("$.data.canResubmit").value(true))
            .andExpect(jsonPath("$.data.linkedAuctionId").doesNotExist())
            .andExpect(jsonPath("$.data.autoAuction.durationHours").value(48))
            .andExpect(jsonPath("$.data.autoAuction.startMode").value("AFTER_APPROVAL"));

        List<Auction> autos = auctionRepository.findByProductIdIn(List.of(productId));
        assertThat(autos).hasSize(1);
        assertThat(autos.get(0).getStatus()).isEqualTo("AUTO_AFTER_APPROVAL");

        // Gửi thẩm định bản nháp
        mockMvc
            .perform(
                post("/api/seller/products/{id}/resubmit", productId)
                    .with(seller())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"note\":\"Gửi thẩm định\"}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"));

        // Auction Admin duyệt sản phẩm → phiên tự động chuyển chờ duyệt phiên, thời lượng giữ 48h
        mockMvc
            .perform(
                patch("/api/admin/auction/products/{id}/moderation", productId)
                    .with(admin())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"decision\":\"APPROVE\"}")
            )
            .andExpect(status().isOk());

        Auction activated = auctionRepository.findByProductIdIn(List.of(productId)).get(0);
        assertThat(activated.getStatus()).isEqualTo("PENDING_REVIEW");
        assertThat(Duration.between(activated.getStartAt(), activated.getEndAt()).toHours()).isEqualTo(48);
        assertThat(activated.getStartAt()).isAfter(Instant.now().minus(5, ChronoUnit.MINUTES));
    }

    @Test
    @Transactional
    void submitWithoutImageAndInvalidAutoAuctionAreRejected() throws Exception {
        String noImage = body(false, null).replace("\"imageUrls\":[\"/api/files/patek-form.png\"]", "\"imageUrls\":[]");
        mockMvc
            .perform(post("/api/seller/products").with(seller()).contentType(MediaType.APPLICATION_JSON).content(noImage))
            .andExpect(status().isBadRequest());

        String badAuto =
            "{\"enabled\":true,\"startingPrice\":700000000,\"reservePrice\":600000000,\"bidIncrement\":10000000," +
            "\"durationHours\":48,\"startMode\":\"AFTER_APPROVAL\"}";
        mockMvc
            .perform(post("/api/seller/products").with(seller()).contentType(MediaType.APPLICATION_JSON).content(body(false, badAuto)))
            .andExpect(status().isBadRequest());

        String badDuration =
            "{\"enabled\":true,\"startingPrice\":600000000,\"bidIncrement\":10000000,\"durationHours\":36,\"startMode\":\"AFTER_APPROVAL\"}";
        mockMvc
            .perform(post("/api/seller/products").with(seller()).contentType(MediaType.APPLICATION_JSON).content(body(false, badDuration)))
            .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    void scheduledAutoAuctionKeepsFutureStartAndProductWithAutoAuctionCanBeDeleted() throws Exception {
        Instant start = Instant.now().plus(5, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        String auto =
            "{\"enabled\":true,\"startingPrice\":600000000,\"bidIncrement\":10000000,\"durationHours\":24," +
            "\"startMode\":\"SCHEDULED\",\"startAt\":\"" +
            start +
            "\"}";
        String res = mockMvc
            .perform(post("/api/seller/products").with(seller()).contentType(MediaType.APPLICATION_JSON).content(body(false, auto)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"))
            .andReturn()
            .getResponse()
            .getContentAsString();
        JsonNode node = om.readTree(res);
        long productId = node.path("data").path("productId").asLong();
        Auction auto1 = auctionRepository.findByProductIdIn(List.of(productId)).get(0);
        assertThat(auto1.getStatus()).isEqualTo("AUTO_SCHEDULED");
        assertThat(auto1.getStartAt()).isEqualTo(start);

        mockMvc.perform(delete("/api/seller/products/{id}", productId).with(seller())).andExpect(status().isOk());
        assertThat(productRepository.findById(productId)).isEmpty();
        assertThat(auctionRepository.findByProductIdIn(List.of(productId))).isEmpty();
    }
}
