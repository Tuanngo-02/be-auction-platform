package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.service.dto.ResubmitProductRequestDTO;
import com.auction.system.service.dto.SellerProductRequestDTO;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for {@link SellerProductController} and {@link CategoryController}.
 */
@AutoConfigureMockMvc
@IntegrationTest
class SellerProductIT {

    private static final String SELLER_A_LOGIN = "seller_a_prod_it";
    private static final String SELLER_B_LOGIN = "seller_b_prod_it";
    private static final String BIDDER_LOGIN = "bidder_prod_it";
    private static final String ADMIN_LOGIN = "admin_mod_prod_it";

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
    private ProductImageRepository productImageRepository;

    @Autowired
    private ImageAnalysisRepository imageAnalysisRepository;

    @Autowired
    private ProductModerationRepository productModerationRepository;

    @Autowired
    private AuctionRepository auctionRepository;

    private User sellerA;
    private User sellerB;
    private User adminUser;
    private Category categoryWatch;
    private Category categoryTech;

    @BeforeEach
    void initData() {
        sellerA = createUser(SELLER_A_LOGIN, "seller_a_prod_it@example.com", "Seller A");
        sellerB = createUser(SELLER_B_LOGIN, "seller_b_prod_it@example.com", "Seller B");
        createUser(BIDDER_LOGIN, "bidder_prod_it@example.com", "Bidder User");
        adminUser = createUser(ADMIN_LOGIN, "admin_mod_prod_it@example.com", "Auction Admin");

        categoryWatch = new Category();
        categoryWatch.setCategoryName("Đồng hồ kiểm thử " + RandomStringUtils.insecure().nextAlphanumeric(6));
        categoryWatch = categoryRepository.saveAndFlush(categoryWatch);

        categoryTech = new Category();
        categoryTech.setCategoryName("Công nghệ kiểm thử " + RandomStringUtils.insecure().nextAlphanumeric(6));
        categoryTech = categoryRepository.saveAndFlush(categoryTech);
    }

    private User createUser(String login, String email, String fullName) {
        User user = new User();
        user.setLogin(login);
        user.setEmail(email);
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setFullName(fullName);
        user.setFirstName(fullName);
        user.setLastName("Test");
        user.setLangKey("vi");
        return userRepository.saveAndFlush(user);
    }

    @Test
    @Transactional
    void getCategoriesAndConditionsArePublic() throws Exception {
        mockMvc
            .perform(get("/api/categories").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data[*].categoryId").value(hasItem(categoryWatch.getId().intValue())))
            .andExpect(jsonPath("$.data[*].categoryName").value(hasItem(categoryWatch.getCategoryName())));

        mockMvc
            .perform(get("/api/categories/conditions").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data", hasSize(4)))
            .andExpect(jsonPath("$.data[0].code").value("NEW"))
            .andExpect(jsonPath("$.data[0].label").value("Mới 100% nguyên hộp"))
            .andExpect(jsonPath("$.data[3].code").value("ANTIQUE"));
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    @SuppressWarnings("unchecked")
    void fullProductLifecycleCreateViewListUpdateDeleteImageAndDelete() throws Exception {
        // 1. Tạo sản phẩm mới kèm 2 ảnh
        SellerProductRequestDTO createReq = new SellerProductRequestDTO();
        createReq.setProductInformation("Đồng hồ Omega Seamaster 300M chính hãng fullbox");
        createReq.setCategoryId(categoryWatch.getId());
        createReq.setCondition("LIKE_NEW");
        createReq.setImageUrls(List.of("/api/files/omega-1.png", "/api/files/omega-2.png"));

        String createResponse = mockMvc
            .perform(post("/api/seller/products").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(createReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.statusCode").value(201))
            .andExpect(jsonPath("$.data.productId").isNumber())
            .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"))
            .andReturn()
            .getResponse()
            .getContentAsString();

        Map<String, Object> createEnvelope = om.readValue(createResponse, Map.class);
        Long productId = ((Number) ((Map<String, Object>) createEnvelope.get("data")).get("productId")).longValue();

        List<ProductImage> createdImages = productImageRepository.findByProductIdOrderByIdAsc(productId);
        assertThat(createdImages).hasSize(2);
        List<Long> createdImageIds = createdImages.stream().map(ProductImage::getId).toList();
        List<ImageAnalysis> createdAnalyses = imageAnalysisRepository.findByImageIdInOrderByAnalyzedAtDescIdDesc(createdImageIds);
        assertThat(createdAnalyses).hasSize(2);
        assertThat(createdAnalyses).allSatisfy(a -> assertThat(a.getIsAiGenerated()).isFalse());

        // 2. Xem chi tiết sản phẩm + kết quả kiểm duyệt AI
        mockMvc
            .perform(get("/api/seller/products/{productId}", productId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.productId").value(productId.intValue()))
            .andExpect(jsonPath("$.data.productInformation").value(createReq.getProductInformation()))
            .andExpect(jsonPath("$.data.categoryId").value(categoryWatch.getId().intValue()))
            .andExpect(jsonPath("$.data.categoryName").value(categoryWatch.getCategoryName()))
            .andExpect(jsonPath("$.data.condition").value("LIKE_NEW"))
            .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
            .andExpect(jsonPath("$.data.aiCheckStatus").value("PASSED"))
            .andExpect(jsonPath("$.data.images", hasSize(2)))
            .andExpect(jsonPath("$.data.images[0].imageUrl").value("/api/files/omega-1.png"))
            .andExpect(jsonPath("$.data.images[0].isAiGenerated").value(false))
            .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"))
            .andExpect(jsonPath("$.data.latestModeration").isEmpty())
            .andExpect(jsonPath("$.data.canEdit").value(true))
            .andExpect(jsonPath("$.data.canResubmit").value(false))
            .andExpect(jsonPath("$.data.linkedAuctionId").isEmpty());

        // 3. Lọc danh sách sản phẩm theo keyword, categoryId, approvalStatus
        mockMvc
            .perform(
                get("/api/seller/products")
                    .param("keyword", "seamaster")
                    .param("categoryId", categoryWatch.getId().toString())
                    .param("approvalStatus", "PENDING")
                    .param("page", "0")
                    .param("size", "10")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].productId").value(productId.intValue()))
            .andExpect(jsonPath("$.data.items[0].thumbnailUrl").value("/api/files/omega-1.png"))
            .andExpect(jsonPath("$.data.items[0].imageCount").value(2))
            .andExpect(jsonPath("$.data.items[0].aiCheckStatus").value("PASSED"))
            .andExpect(jsonPath("$.data.items[0].createdAt").isNotEmpty());

        // 4. Sửa sản phẩm và thêm 1 ảnh mới (giữ nguyên 2 ảnh cũ)
        SellerProductRequestDTO updateReq = new SellerProductRequestDTO();
        updateReq.setProductInformation("Đồng hồ Omega Seamaster 300M bản cập nhật đầy đủ giấy tờ");
        updateReq.setCategoryId(categoryTech.getId());
        updateReq.setCondition("NEW");
        updateReq.setImageUrls(List.of("/api/files/omega-3.png"));

        mockMvc
            .perform(
                put("/api/seller/products/{productId}", productId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.productId").value(productId.intValue()))
            .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"));

        List<ProductImage> imagesAfterUpdate = productImageRepository.findByProductIdOrderByIdAsc(productId);
        assertThat(imagesAfterUpdate).hasSize(3);
        Long imageIdToDelete = imagesAfterUpdate.get(0).getId();

        // 5. Xóa 1 ảnh của sản phẩm
        mockMvc
            .perform(delete("/api/seller/products/{productId}/images/{imageId}", productId, imageIdToDelete))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data").isEmpty());

        List<ProductImage> remainingImages = productImageRepository.findByProductIdOrderByIdAsc(productId);
        assertThat(remainingImages).hasSize(2);
        List<Long> remainingImageIds = remainingImages.stream().map(ProductImage::getId).toList();

        // Thêm 1 bản ghi moderation để kiểm tra xóa sản phẩm xóa luôn moderation, image, analysis
        ProductModeration moderation = new ProductModeration();
        moderation.setProductId(productId);
        moderation.setAdminId(adminUser.getId());
        moderation.setDecision("WAITING_SUPPLEMENT");
        moderation.setNote("Cần bổ sung thêm ảnh mặt sau");
        productModerationRepository.saveAndFlush(moderation);

        // 6. Xóa sản phẩm
        mockMvc
            .perform(delete("/api/seller/products/{productId}", productId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data").isEmpty());

        assertThat(productRepository.findById(productId)).isEmpty();
        assertThat(productImageRepository.findByProductIdOrderByIdAsc(productId)).isEmpty();
        assertThat(imageAnalysisRepository.findByImageIdInOrderByAnalyzedAtDescIdDesc(remainingImageIds)).isEmpty();
        assertThat(productModerationRepository.findByProductIdOrderByCreatedAtDescIdDesc(productId)).isEmpty();

        mockMvc.perform(get("/api/seller/products/{productId}", productId)).andExpect(status().isNotFound());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void resubmitFailsOnInvalidStatusAndSucceedsOnRejectedKeepingModerationHistory() throws Exception {
        Product product = new Product();
        product.setSellerId(sellerA.getId());
        product.setCategoryId(categoryWatch.getId());
        product.setProductInformation("Bình gốm cổ thời Lý còn nguyên vẹn");
        product.setCondition("USED");
        product.setApprovalStatus("PENDING");
        product.setCreatedAt(Instant.now());
        product = productRepository.saveAndFlush(product);

        ResubmitProductRequestDTO resubmitReq = new ResubmitProductRequestDTO();
        resubmitReq.setNote("Đã cập nhật thông tin");

        // Trạng thái PENDING không được resubmit -> 400
        mockMvc
            .perform(
                post("/api/seller/products/{productId}/resubmit", product.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(resubmitReq))
            )
            .andExpect(status().isBadRequest());

        // Chuyển sang REJECTED và thêm lịch sử kiểm duyệt
        product.setApprovalStatus("REJECTED");
        productRepository.saveAndFlush(product);

        ProductModeration oldMod = new ProductModeration();
        oldMod.setProductId(product.getId());
        oldMod.setAdminId(adminUser.getId());
        oldMod.setDecision("WAITING_SUPPLEMENT");
        oldMod.setNote("Thiếu ảnh tem");
        oldMod.setCreatedAt(Instant.now().minus(2, ChronoUnit.HOURS));
        productModerationRepository.saveAndFlush(oldMod);

        ProductModeration latestMod = new ProductModeration();
        latestMod.setProductId(product.getId());
        latestMod.setAdminId(adminUser.getId());
        latestMod.setDecision("REJECTED");
        latestMod.setNote("Ảnh mờ, vui lòng chụp rõ hơn");
        latestMod.setCreatedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        productModerationRepository.saveAndFlush(latestMod);

        mockMvc
            .perform(get("/api/seller/products/{productId}", product.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.canEdit").value(true))
            .andExpect(jsonPath("$.data.canResubmit").value(true))
            .andExpect(jsonPath("$.data.latestModeration.decision").value("REJECTED"))
            .andExpect(jsonPath("$.data.latestModeration.reason").value("Ảnh mờ, vui lòng chụp rõ hơn"))
            .andExpect(jsonPath("$.data.latestModeration.adminId").value(adminUser.getId().intValue()))
            .andExpect(jsonPath("$.data.latestModeration.decidedAt").isNotEmpty());

        // Resubmit khi REJECTED -> 200, trạng thái chuyển PENDING, giữ nguyên lịch sử moderation
        mockMvc
            .perform(
                post("/api/seller/products/{productId}/resubmit", product.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(resubmitReq))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.productId").value(product.getId().intValue()))
            .andExpect(jsonPath("$.data.approvalStatus").value("PENDING"));

        assertThat(productModerationRepository.findByProductIdOrderByCreatedAtDescIdDesc(product.getId())).hasSize(2);
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void linkedAuctionBlocksUpdateDeleteImageAndDeleteProduct() throws Exception {
        Product product = new Product();
        product.setSellerId(sellerA.getId());
        product.setCategoryId(categoryWatch.getId());
        product.setProductInformation("Đồng hồ Patek Philippe đã gắn phiên đấu giá");
        product.setCondition("NEW");
        product.setApprovalStatus("PENDING");
        product = productRepository.saveAndFlush(product);

        ProductImage img = new ProductImage();
        img.setProductId(product.getId());
        img.setImageUrl("/api/files/patek.png");
        img = productImageRepository.saveAndFlush(img);

        Auction auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(new BigDecimal("10000000.00"));
        auction.setReservePrice(new BigDecimal("20000000.00"));
        auction.setBidIncrement(new BigDecimal("500000.00"));
        auction.setStartAt(Instant.now().plus(1, ChronoUnit.DAYS));
        auction.setEndAt(Instant.now().plus(3, ChronoUnit.DAYS));
        auction.setStatus("SCHEDULED");
        auction = auctionRepository.saveAndFlush(auction);

        mockMvc
            .perform(get("/api/seller/products/{productId}", product.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.linkedAuctionId").value(auction.getId().intValue()))
            .andExpect(jsonPath("$.data.canEdit").value(false));

        mockMvc
            .perform(get("/api/seller/products").param("size", "100"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[?(@.productId == " + product.getId() + ")].auctionId").value(auction.getId().intValue()))
            .andExpect(jsonPath("$.data.items[?(@.productId == " + product.getId() + ")].auctionStatus").value("SCHEDULED"));

        SellerProductRequestDTO updateReq = new SellerProductRequestDTO();
        updateReq.setProductInformation("Cố gắng sửa sản phẩm đã gắn phiên đấu giá");
        updateReq.setCategoryId(categoryWatch.getId());
        updateReq.setCondition("NEW");

        mockMvc
            .perform(
                put("/api/seller/products/{productId}", product.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isBadRequest());

        mockMvc
            .perform(delete("/api/seller/products/{productId}/images/{imageId}", product.getId(), img.getId()))
            .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/api/seller/products/{productId}", product.getId())).andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void sellerACannotViewUpdateDeleteOrResubmitSellerBProduct() throws Exception {
        Product sellerBProduct = new Product();
        sellerBProduct.setSellerId(sellerB.getId());
        sellerBProduct.setCategoryId(categoryWatch.getId());
        sellerBProduct.setProductInformation("Sản phẩm thuộc sở hữu của Seller B");
        sellerBProduct.setCondition("NEW");
        sellerBProduct.setApprovalStatus("REJECTED");
        sellerBProduct = productRepository.saveAndFlush(sellerBProduct);

        ProductImage sellerBImage = new ProductImage();
        sellerBImage.setProductId(sellerBProduct.getId());
        sellerBImage.setImageUrl("/api/files/seller-b.png");
        sellerBImage = productImageRepository.saveAndFlush(sellerBImage);

        // Danh sách của Seller A không chứa sản phẩm của Seller B
        mockMvc.perform(get("/api/seller/products")).andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));

        // Seller A xem chi tiết sản phẩm của Seller B -> 403
        mockMvc.perform(get("/api/seller/products/{productId}", sellerBProduct.getId())).andExpect(status().isForbidden());

        // Seller A sửa sản phẩm của Seller B -> 403
        SellerProductRequestDTO updateReq = new SellerProductRequestDTO();
        updateReq.setProductInformation("Cố gắng sửa sản phẩm của người khác");
        updateReq.setCategoryId(categoryWatch.getId());
        updateReq.setCondition("USED");

        mockMvc
            .perform(
                put("/api/seller/products/{productId}", sellerBProduct.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isForbidden());

        // Seller A xóa ảnh sản phẩm của Seller B -> 403
        mockMvc
            .perform(delete("/api/seller/products/{productId}/images/{imageId}", sellerBProduct.getId(), sellerBImage.getId()))
            .andExpect(status().isForbidden());

        // Seller A xóa sản phẩm của Seller B -> 403
        mockMvc.perform(delete("/api/seller/products/{productId}", sellerBProduct.getId())).andExpect(status().isForbidden());

        // Seller A gửi lại kiểm duyệt sản phẩm của Seller B -> 403
        mockMvc.perform(post("/api/seller/products/{productId}/resubmit", sellerBProduct.getId())).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    @WithMockUser(username = BIDDER_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void bidderCannotAccessSellerProductsReturnsForbidden() throws Exception {
        mockMvc.perform(get("/api/seller/products")).andExpect(status().isForbidden());

        SellerProductRequestDTO createReq = new SellerProductRequestDTO();
        createReq.setProductInformation("Bidder không được tạo sản phẩm đấu giá");
        createReq.setCategoryId(categoryWatch.getId());
        createReq.setCondition("NEW");

        mockMvc
            .perform(post("/api/seller/products").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(createReq)))
            .andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    void unauthenticatedCannotAccessSellerProductsReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/seller/products")).andExpect(status().isUnauthorized());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void createProductWithInvalidFieldsReturnsBadRequest() throws Exception {
        // Thông tin quá ngắn (< 5 ký tự)
        SellerProductRequestDTO shortInfoReq = new SellerProductRequestDTO();
        shortInfoReq.setProductInformation("abc");
        shortInfoReq.setCategoryId(categoryWatch.getId());
        shortInfoReq.setCondition("NEW");

        mockMvc
            .perform(post("/api/seller/products").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(shortInfoReq)))
            .andExpect(status().isBadRequest());

        // Condition không hợp lệ
        SellerProductRequestDTO badConditionReq = new SellerProductRequestDTO();
        badConditionReq.setProductInformation("Sản phẩm với tình trạng không hợp lệ");
        badConditionReq.setCategoryId(categoryWatch.getId());
        badConditionReq.setCondition("INVALID_CONDITION");

        mockMvc
            .perform(post("/api/seller/products").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(badConditionReq)))
            .andExpect(status().isBadRequest());

        // Category không tồn tại
        SellerProductRequestDTO badCategoryReq = new SellerProductRequestDTO();
        badCategoryReq.setProductInformation("Sản phẩm với danh mục không tồn tại");
        badCategoryReq.setCategoryId(999999L);
        badCategoryReq.setCondition("NEW");

        mockMvc
            .perform(post("/api/seller/products").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(badCategoryReq)))
            .andExpect(status().isBadRequest());
    }
}
