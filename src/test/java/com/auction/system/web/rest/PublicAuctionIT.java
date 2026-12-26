package com.auction.system.web.rest;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.ProductInfoFormat;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Integration tests for {@link PublicAuctionController}. */
@AutoConfigureMockMvc
@IntegrationTest
class PublicAuctionIT {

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
    private AuctionRepository auctionRepository;

    private Product product;

    @BeforeEach
    void initData() {
        User seller = new User();
        seller.setLogin("seller_public_auc_it");
        seller.setEmail("seller_public_auc_it@example.com");
        seller.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        seller.setActivated(true);
        seller.setFullName("Gia Bảo Luxury");
        seller.setLangKey("vi");
        seller.setSellerVerificationStatus("VERIFIED");
        seller = userRepository.saveAndFlush(seller);

        Category category = new Category();
        category.setCategoryName("Danh mục public IT " + RandomStringUtils.insecure().nextAlphanumeric(6));
        category = categoryRepository.saveAndFlush(category);

        product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(category.getId());
        product.setProductInformation(
            ProductInfoFormat.compose("Đồng hồ Patek Philippe Calatrava", "Patek Philippe", "2022", "Thụy Sĩ", "Fullbox, máy chạy chuẩn.")
        );
        product.setCondition("LIKE_NEW");
        product.setApprovalStatus("APPROVED");
        product.setCreatedAt(Instant.now());
        product = productRepository.saveAndFlush(product);

        ProductImage image = new ProductImage();
        image.setProductId(product.getId());
        image.setImageUrl("/api/files/public-it.jpg");
        productImageRepository.saveAndFlush(image);
    }

    private Auction auction(String status) {
        Auction a = new Auction();
        a.setProductId(product.getId());
        a.setStartingPrice(new BigDecimal("100000000"));
        a.setReservePrice(new BigDecimal("150000000"));
        a.setBidIncrement(new BigDecimal("1000000"));
        a.setStartAt(Instant.now().minus(1, ChronoUnit.HOURS));
        a.setEndAt(Instant.now().plus(1, ChronoUnit.DAYS));
        a.setStatus(status);
        return auctionRepository.saveAndFlush(a);
    }

    @Test
    @Transactional
    void activeAuctionReturnsStructuredProductWithoutReservePrice() throws Exception {
        Auction a = auction("ACTIVE");
        mockMvc
            .perform(get("/api/auctions/{id}", a.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.auctionId").value(a.getId()))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.reservePrice").doesNotExist())
            .andExpect(jsonPath("$.data.hasReservePrice").value(true))
            .andExpect(jsonPath("$.data.product.productName").value("Đồng hồ Patek Philippe Calatrava"))
            .andExpect(jsonPath("$.data.product.brand").value("Patek Philippe"))
            .andExpect(jsonPath("$.data.product.description").value("Fullbox, máy chạy chuẩn."))
            .andExpect(jsonPath("$.data.product.images", hasSize(1)))
            .andExpect(jsonPath("$.data.product.seller.fullName").value("Gia Bảo Luxury"))
            .andExpect(jsonPath("$.data.product.seller.sellerVerificationStatus").value("VERIFIED"));
    }

    @Test
    @Transactional
    void listShowsOngoingAuctionsFirstAcrossPages() throws Exception {
        Auction finished = auction("FINISHED");
        finished.setEndAt(Instant.now().minus(1, ChronoUnit.MINUTES));
        auctionRepository.saveAndFlush(finished);
        Auction scheduled = auction("SCHEDULED");
        Auction active = auction("ACTIVE");
        active.setEndAt(Instant.now().plus(5, ChronoUnit.DAYS));
        auctionRepository.saveAndFlush(active);

        String categoryId = product.getCategoryId().toString();
        mockMvc
            .perform(get("/api/auctions").param("categoryId", categoryId).param("size", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.content", hasSize(2)))
            .andExpect(jsonPath("$.data.content[0].auctionId").value(active.getId()))
            .andExpect(jsonPath("$.data.content[1].auctionId").value(scheduled.getId()));
        mockMvc
            .perform(get("/api/auctions").param("categoryId", categoryId).param("size", "2").param("page", "1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.content", hasSize(1)))
            .andExpect(jsonPath("$.data.content[0].auctionId").value(finished.getId()));
    }

    @Test
    @Transactional
    void unapprovedAuctionIsNotPublic() throws Exception {
        Auction pending = auction("PENDING_REVIEW");
        mockMvc.perform(get("/api/auctions/{id}", pending.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/auctions/{id}", 99_999_999L)).andExpect(status().isNotFound());
    }
}
