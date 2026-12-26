package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.service.SellerAuctionService;
import com.auction.system.service.dto.SellerAuctionCreateRequestDTO;
import com.auction.system.service.dto.SellerAuctionUpdateRequestDTO;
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
 * Integration tests for {@link SellerAuctionController} and {@link AuctionBidController}.
 */
@AutoConfigureMockMvc
@IntegrationTest
class SellerAuctionIT {

    private static final String SELLER_A_LOGIN = "seller_a_auc_it";
    private static final String SELLER_B_LOGIN = "seller_b_auc_it";
    private static final String BIDDER_1_LOGIN = "bidder_1_auc_it";
    private static final String BIDDER_2_LOGIN = "bidder_2_auc_it";
    private static final String ADMIN_LOGIN = "admin_auc_it";
    private static final String SUPER_ADMIN_LOGIN = "super_admin_auc_it";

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
    private AuctionRepository auctionRepository;

    @Autowired
    private AuctionModerationRepository auctionModerationRepository;

    @Autowired
    private AuctionParticipationRepository auctionParticipationRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private AuctionResultRepository auctionResultRepository;

    @Autowired
    private AuctionOrderRepository auctionOrderRepository;

    private User sellerA;
    private User sellerB;
    private User bidder1;
    private User bidder2;
    private User adminUser;
    private Category category;

    @BeforeEach
    void initData() {
        sellerA = createUser(SELLER_A_LOGIN, "seller_a_auc_it@example.com", "Seller A");
        sellerB = createUser(SELLER_B_LOGIN, "seller_b_auc_it@example.com", "Seller B");
        bidder1 = createUser(BIDDER_1_LOGIN, "bidder_1_auc_it@example.com", "Bidder One");
        bidder2 = createUser(BIDDER_2_LOGIN, "bidder_2_auc_it@example.com", "Bidder Two");
        adminUser = createUser(ADMIN_LOGIN, "admin_auc_it@example.com", "Auction Admin");
        createUser(SUPER_ADMIN_LOGIN, "super_admin_auc_it@example.com", "Super Admin");

        category = new Category();
        category.setCategoryName("Danh mục đấu giá IT " + RandomStringUtils.insecure().nextAlphanumeric(6));
        category = categoryRepository.saveAndFlush(category);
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

    private Product createProduct(User seller, String info, String approvalStatus, String imageUrl) {
        Product product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(category.getId());
        product.setProductInformation(info);
        product.setCondition("NEW");
        product.setApprovalStatus(approvalStatus);
        product.setCreatedAt(Instant.now());
        product = productRepository.saveAndFlush(product);

        if (imageUrl != null) {
            ProductImage image = new ProductImage();
            image.setProductId(product.getId());
            image.setImageUrl(imageUrl);
            productImageRepository.saveAndFlush(image);
        }
        return product;
    }

    private Auction createAuctionEntity(
        Product product,
        String status,
        BigDecimal startingPrice,
        BigDecimal reservePrice,
        BigDecimal bidIncrement,
        Instant startAt,
        Instant endAt
    ) {
        Auction auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(startingPrice);
        auction.setReservePrice(reservePrice);
        auction.setBidIncrement(bidIncrement);
        auction.setStartAt(startAt);
        auction.setEndAt(endAt);
        auction.setStatus(status);
        return auctionRepository.saveAndFlush(auction);
    }

    private void addParticipation(Long auctionId, Long bidderId) {
        AuctionParticipation participation = new AuctionParticipation();
        participation.setAuctionId(auctionId);
        participation.setBidderId(bidderId);
        participation.setEligibilityStatus("ELIGIBLE");
        auctionParticipationRepository.saveAndFlush(participation);
    }

    private Bid addBid(Long auctionId, Long bidderId, BigDecimal amount, Instant placedAt, String validityStatus) {
        Bid bid = new Bid();
        bid.setAuctionId(auctionId);
        bid.setBidderId(bidderId);
        bid.setBidAmount(amount);
        bid.setPlacedAt(placedAt);
        bid.setValidityStatus(validityStatus);
        return bidRepository.saveAndFlush(bid);
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    @SuppressWarnings("unchecked")
    void fullSellerAuctionLifecycleCreateListDetailUpdateSubmitAndDelete() throws Exception {
        Product product1 = createProduct(sellerA, "Đồng hồ Rolex Submariner 2025 Fullbox", "APPROVED", "/api/files/rolex-sub.png");
        Product product2 = createProduct(sellerA, "Bình gốm cổ Bát Tràng men lam", "APPROVED", "/api/files/gom-bat-trang.png");

        Instant start1 = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant end1 = start1.plus(5, ChronoUnit.DAYS);

        // 1. Tạo phiên DRAFT
        SellerAuctionCreateRequestDTO createReq = new SellerAuctionCreateRequestDTO();
        createReq.setProductId(product1.getId());
        createReq.setStartingPrice(new BigDecimal("10000000.00"));
        createReq.setReservePrice(new BigDecimal("15000000.00"));
        createReq.setBidIncrement(new BigDecimal("500000.00"));
        createReq.setStartAt(start1);
        createReq.setEndAt(end1);
        createReq.setSubmitForReview(false);

        String createResp = mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(createReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.statusCode").value(201))
            .andExpect(jsonPath("$.data.auctionId").isNumber())
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andReturn()
            .getResponse()
            .getContentAsString();

        Map<String, Object> createMap = om.readValue(createResp, Map.class);
        Long auctionId = ((Number) ((Map<String, Object>) createMap.get("data")).get("auctionId")).longValue();

        // 2. Danh sách phiên lọc theo status + keyword
        String listResp = mockMvc
            .perform(
                get("/api/seller/auctions").param("status", "DRAFT").param("keyword", "submariner").param("page", "0").param("size", "10")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].auctionId").value(auctionId.intValue()))
            .andExpect(jsonPath("$.data.items[0].productId").value(product1.getId().intValue()))
            .andExpect(jsonPath("$.data.items[0].thumbnailUrl").value("/api/files/rolex-sub.png"))
            .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"))
            .andExpect(jsonPath("$.data.items[0].bidCount").value(0))
            .andReturn()
            .getResponse()
            .getContentAsString();

        Map<String, Object> listData = (Map<String, Object>) om.readValue(listResp, Map.class).get("data");
        Map<String, Object> firstItem = ((List<Map<String, Object>>) listData.get("items")).get(0);
        assertThat(new BigDecimal(String.valueOf(firstItem.get("currentPrice")))).isEqualByComparingTo("10000000.00");

        // 3. Chi tiết phiên DRAFT
        mockMvc
            .perform(get("/api/seller/auctions/{auctionId}", auctionId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.auctionId").value(auctionId.intValue()))
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andExpect(jsonPath("$.data.bidCount").value(0))
            .andExpect(jsonPath("$.data.product.productId").value(product1.getId().intValue()))
            .andExpect(jsonPath("$.data.product.categoryName").value(category.getCategoryName()))
            .andExpect(jsonPath("$.data.product.condition").value("NEW"))
            .andExpect(jsonPath("$.data.product.approvalStatus").value("APPROVED"))
            .andExpect(jsonPath("$.data.product.images", hasSize(1)))
            .andExpect(jsonPath("$.data.product.images[0].imageUrl").value("/api/files/rolex-sub.png"))
            .andExpect(jsonPath("$.data.latestModeration").value(nullValue()))
            .andExpect(jsonPath("$.data.canEdit").value(true))
            .andExpect(jsonPath("$.data.canSubmit").value(true))
            .andExpect(jsonPath("$.data.canDelete").value(true));

        // 4. Cập nhật phiên DRAFT
        SellerAuctionUpdateRequestDTO updateReq = new SellerAuctionUpdateRequestDTO();
        updateReq.setStartingPrice(new BigDecimal("12000000.00"));
        updateReq.setReservePrice(new BigDecimal("18000000.00"));
        updateReq.setBidIncrement(new BigDecimal("1000000.00"));
        updateReq.setStartAt(start1.plus(1, ChronoUnit.DAYS));
        updateReq.setEndAt(end1.plus(1, ChronoUnit.DAYS));

        mockMvc
            .perform(
                put("/api/seller/auctions/{auctionId}", auctionId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.auctionId").value(auctionId.intValue()))
            .andExpect(jsonPath("$.data.status").value("DRAFT"));

        // 5. Gửi duyệt phiên DRAFT -> PENDING_REVIEW
        mockMvc
            .perform(post("/api/seller/auctions/{auctionId}/submit", auctionId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.auctionId").value(auctionId.intValue()))
            .andExpect(jsonPath("$.data.status").value("PENDING_REVIEW"));

        // Đang PENDING_REVIEW: không được sửa, gửi lại hoặc xóa -> 400
        mockMvc
            .perform(
                put("/api/seller/auctions/{auctionId}", auctionId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/seller/auctions/{auctionId}/submit", auctionId)).andExpect(status().isBadRequest());
        mockMvc.perform(delete("/api/seller/auctions/{auctionId}", auctionId)).andExpect(status().isBadRequest());

        // 6. Tạo và xóa phiên DRAFT trên product2 (KHÔNG xóa product2)
        Auction draft2 = createAuctionEntity(
            product2,
            "DRAFT",
            new BigDecimal("5000000.00"),
            null,
            new BigDecimal("200000.00"),
            start1,
            end1
        );

        mockMvc
            .perform(delete("/api/seller/auctions/{auctionId}", draft2.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data").value(nullValue()));

        assertThat(auctionRepository.findById(draft2.getId())).isEmpty();
        assertThat(productRepository.findById(product2.getId())).isPresent();
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void createWithSubmitForReviewAndUnapprovedProductRules() throws Exception {
        Product approvedProduct = createProduct(sellerA, "Sản phẩm đã duyệt tạo phiên ngay", "APPROVED", null);
        Product pendingProduct = createProduct(sellerA, "Sản phẩm chưa duyệt", "PENDING", null);

        Instant start = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant end = start.plus(3, ChronoUnit.DAYS);

        // submitForReview=true trên sản phẩm APPROVED -> PENDING_REVIEW
        SellerAuctionCreateRequestDTO submitReq = new SellerAuctionCreateRequestDTO();
        submitReq.setProductId(approvedProduct.getId());
        submitReq.setStartingPrice(new BigDecimal("1000000.00"));
        submitReq.setBidIncrement(new BigDecimal("100000.00"));
        submitReq.setStartAt(start);
        submitReq.setEndAt(end);
        submitReq.setSubmitForReview(true);

        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(submitReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.status").value("PENDING_REVIEW"));

        // Không được tạo thêm phiên thứ 2 chưa kết thúc trên cùng sản phẩm -> 400
        submitReq.setSubmitForReview(false);
        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(submitReq)))
            .andExpect(status().isBadRequest());

        // submitForReview=true trên sản phẩm chưa APPROVED -> 400
        SellerAuctionCreateRequestDTO pendingSubmitReq = new SellerAuctionCreateRequestDTO();
        pendingSubmitReq.setProductId(pendingProduct.getId());
        pendingSubmitReq.setStartingPrice(new BigDecimal("1000000.00"));
        pendingSubmitReq.setBidIncrement(new BigDecimal("100000.00"));
        pendingSubmitReq.setStartAt(start);
        pendingSubmitReq.setEndAt(end);
        pendingSubmitReq.setSubmitForReview(true);

        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(pendingSubmitReq)))
            .andExpect(status().isBadRequest());

        // Lưu DRAFT trên sản phẩm chưa APPROVED -> 201, nhưng không được submit -> 400
        pendingSubmitReq.setSubmitForReview(false);
        String draftResp = mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(pendingSubmitReq)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andReturn()
            .getResponse()
            .getContentAsString();

        @SuppressWarnings("unchecked")
        Long draftId = ((Number) ((Map<String, Object>) om.readValue(draftResp, Map.class).get("data")).get("auctionId")).longValue();

        mockMvc.perform(post("/api/seller/auctions/{auctionId}/submit", draftId)).andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void rejectedAuctionShowsModerationAndEditingTransitionsToDraft() throws Exception {
        Product product = createProduct(sellerA, "Máy ảnh Leica M11 phiên bị từ chối", "APPROVED", null);
        Instant start = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant end = start.plus(4, ChronoUnit.DAYS);

        Auction rejected = createAuctionEntity(
            product,
            "REJECTED",
            new BigDecimal("50000000.00"),
            new BigDecimal("60000000.00"),
            new BigDecimal("1000000.00"),
            start,
            end
        );

        AuctionModeration moderation = new AuctionModeration();
        moderation.setAuctionId(rejected.getId());
        moderation.setAdminId(adminUser.getId());
        moderation.setActionType("REJECT");
        moderation.setCreatedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        auctionModerationRepository.saveAndFlush(moderation);

        mockMvc
            .perform(get("/api/seller/auctions/{auctionId}", rejected.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("REJECTED"))
            .andExpect(jsonPath("$.data.latestModeration.actionType").value("REJECT"))
            .andExpect(jsonPath("$.data.latestModeration.adminId").value(adminUser.getId().intValue()))
            .andExpect(jsonPath("$.data.latestModeration.actionTime").isNotEmpty())
            .andExpect(jsonPath("$.data.latestModeration.reason").value(nullValue()))
            .andExpect(jsonPath("$.data.canEdit").value(true))
            .andExpect(jsonPath("$.data.canSubmit").value(true))
            .andExpect(jsonPath("$.data.canDelete").value(false));

        // Không được xóa phiên REJECTED -> 400
        mockMvc.perform(delete("/api/seller/auctions/{auctionId}", rejected.getId())).andExpect(status().isBadRequest());

        // Sửa phiên REJECTED -> chuyển sang DRAFT
        SellerAuctionUpdateRequestDTO updateReq = new SellerAuctionUpdateRequestDTO();
        updateReq.setStartingPrice(new BigDecimal("48000000.00"));
        updateReq.setReservePrice(new BigDecimal("58000000.00"));
        updateReq.setBidIncrement(new BigDecimal("1000000.00"));
        updateReq.setStartAt(start.plus(1, ChronoUnit.DAYS));
        updateReq.setEndAt(end.plus(1, ChronoUnit.DAYS));

        mockMvc
            .perform(
                put("/api/seller/auctions/{auctionId}", rejected.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("DRAFT"));
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void unsoldAuctionCanBeRelistedButSoldProductCannot() throws Exception {
        Product unsold = createProduct(sellerA, "Bình gốm chưa bán được", "APPROVED", null);
        Product sold = createProduct(sellerA, "Bình gốm đã bán", "APPROVED", null);
        Auction unsoldAuction = createClosedAuction(unsold, "FINISHED");
        Auction soldAuction = createClosedAuction(sold, "FINISHED");
        Auction rejectedOfSold = createClosedAuction(sold, "REJECTED");
        AuctionResult result = new AuctionResult();
        result.setAuctionId(soldAuction.getId());
        auctionResultRepository.saveAndFlush(result);
        AuctionOrder order = new AuctionOrder();
        order.setAuctionId(soldAuction.getId());
        order.setOrderStatus("UNPAID");
        auctionOrderRepository.saveAndFlush(order);

        expectCanRelist(unsoldAuction, true);
        expectCanRelist(soldAuction, false);
        expectCanRelist(rejectedOfSold, false);
        mockMvc
            .perform(get("/api/seller/auctions").param("keyword", "bình gốm"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[?(@.auctionId == " + unsoldAuction.getId() + ")].canRelist").value(true))
            .andExpect(jsonPath("$.data.items[?(@.auctionId == " + soldAuction.getId() + ")].canRelist").value(false));

        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(relistBody(sold)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.productalreadysold"));
        mockMvc
            .perform(post("/api/seller/auctions/{id}/submit", rejectedOfSold.getId()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.productalreadysold"));

        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(relistBody(unsold)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.status").value("PENDING_REVIEW"));
        // Đã có phiên mới đang chờ duyệt thì không đăng lại lần nữa
        expectCanRelist(unsoldAuction, false);
    }

    private Auction createClosedAuction(Product product, String status) {
        return createAuctionEntity(
            product,
            status,
            new BigDecimal("10000000.00"),
            null,
            new BigDecimal("500000.00"),
            Instant.now().minus(3, ChronoUnit.DAYS),
            Instant.now().minus(1, ChronoUnit.DAYS)
        );
    }

    private void expectCanRelist(Auction auction, boolean expected) throws Exception {
        mockMvc
            .perform(get("/api/seller/auctions/{id}", auction.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.canRelist").value(expected));
    }

    private String relistBody(Product product) {
        return """
        {"productId": %d, "startingPrice": 10000000, "bidIncrement": 500000, "startAt": "%s", "endAt": "%s", "submitForReview": true}
        """.formatted(product.getId(), Instant.now().plus(1, ChronoUnit.DAYS), Instant.now().plus(3, ChronoUnit.DAYS));
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void createAuctionWithInvalidPricingOrScheduleReturnsBadRequest() throws Exception {
        Product product = createProduct(sellerA, "Sản phẩm kiểm thử validate giá và lịch", "APPROVED", null);
        Instant futureStart = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant futureEnd = futureStart.plus(2, ChronoUnit.DAYS);

        // startingPrice <= 0
        SellerAuctionCreateRequestDTO badPrice = new SellerAuctionCreateRequestDTO();
        badPrice.setProductId(product.getId());
        badPrice.setStartingPrice(BigDecimal.ZERO);
        badPrice.setBidIncrement(new BigDecimal("100000.00"));
        badPrice.setStartAt(futureStart);
        badPrice.setEndAt(futureEnd);
        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(badPrice)))
            .andExpect(status().isBadRequest());

        // reservePrice < startingPrice
        SellerAuctionCreateRequestDTO badReserve = new SellerAuctionCreateRequestDTO();
        badReserve.setProductId(product.getId());
        badReserve.setStartingPrice(new BigDecimal("5000000.00"));
        badReserve.setReservePrice(new BigDecimal("4000000.00"));
        badReserve.setBidIncrement(new BigDecimal("100000.00"));
        badReserve.setStartAt(futureStart);
        badReserve.setEndAt(futureEnd);
        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(badReserve)))
            .andExpect(status().isBadRequest());

        // startAt ở quá khứ
        SellerAuctionCreateRequestDTO pastStart = new SellerAuctionCreateRequestDTO();
        pastStart.setProductId(product.getId());
        pastStart.setStartingPrice(new BigDecimal("5000000.00"));
        pastStart.setBidIncrement(new BigDecimal("100000.00"));
        pastStart.setStartAt(Instant.now().minus(1, ChronoUnit.HOURS));
        pastStart.setEndAt(futureEnd);
        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(pastStart)))
            .andExpect(status().isBadRequest());

        // startAt >= endAt
        SellerAuctionCreateRequestDTO badRange = new SellerAuctionCreateRequestDTO();
        badRange.setProductId(product.getId());
        badRange.setStartingPrice(new BigDecimal("5000000.00"));
        badRange.setBidIncrement(new BigDecimal("100000.00"));
        badRange.setStartAt(futureEnd);
        badRange.setEndAt(futureStart);
        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(badRange)))
            .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    @SuppressWarnings("unchecked")
    void activeBidsMaskedAliasAndFinishedAuctionResult() throws Exception {
        Product activeProduct = createProduct(sellerA, "Đồng hồ Omega đang đấu giá", "APPROVED", null);
        Auction activeAuction = createAuctionEntity(
            activeProduct,
            "ACTIVE",
            new BigDecimal("20000000.00"),
            new BigDecimal("30000000.00"),
            new BigDecimal("1000000.00"),
            Instant.now().minus(1, ChronoUnit.DAYS),
            Instant.now().plus(5, ChronoUnit.DAYS)
        );
        addParticipation(activeAuction.getId(), bidder1.getId());
        addParticipation(activeAuction.getId(), bidder2.getId());

        Instant baseTime = Instant.now().minus(6, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        addBid(activeAuction.getId(), bidder1.getId(), new BigDecimal("21000000.00"), baseTime.plus(1, ChronoUnit.HOURS), "VALID");
        addBid(activeAuction.getId(), bidder2.getId(), new BigDecimal("22000000.00"), baseTime.plus(2, ChronoUnit.HOURS), "VALID");
        addBid(activeAuction.getId(), bidder1.getId(), new BigDecimal("23500000.00"), baseTime.plus(3, ChronoUnit.HOURS), "VALID");
        addBid(activeAuction.getId(), bidder2.getId(), new BigDecimal("25000000.00"), baseTime.plus(4, ChronoUnit.HOURS), "VALID");
        addBid(activeAuction.getId(), bidder1.getId(), new BigDecimal("26500000.00"), baseTime.plus(5, ChronoUnit.HOURS), "VALID");

        String bidsResp = mockMvc
            .perform(get("/api/auctions/{auctionId}/bids", activeAuction.getId()).param("page", "0").param("size", "3"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalElements").value(5))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(3))
            .andExpect(jsonPath("$.data.items", hasSize(3)))
            .andExpect(jsonPath("$.data.items[0].bidderAlias").value(SellerAuctionService.formatBidderAlias(bidder1.getId())))
            .andExpect(jsonPath("$.data.items[0].validityStatus").value("VALID"))
            .andExpect(jsonPath("$.data.summary.bidCount").value(5))
            .andExpect(jsonPath("$.data.summary.bidderCount").value(2))
            .andReturn()
            .getResponse()
            .getContentAsString();

        // Đảm bảo không lộ email hay login của bidder
        assertThat(bidsResp).doesNotContain(bidder1.getEmail()).doesNotContain(bidder1.getLogin());
        assertThat(bidsResp).doesNotContain(bidder2.getEmail()).doesNotContain(bidder2.getLogin());

        Map<String, Object> bidsData = (Map<String, Object>) om.readValue(bidsResp, Map.class).get("data");
        Map<String, Object> summary = (Map<String, Object>) bidsData.get("summary");
        assertThat(new BigDecimal(String.valueOf(summary.get("currentPrice")))).isEqualByComparingTo("26500000.00");

        // Kết quả phiên chưa kết thúc -> hasWinner=false, các trường thắng/đơn hàng null
        mockMvc
            .perform(get("/api/seller/auctions/{auctionId}/result", activeAuction.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.auctionId").value(activeAuction.getId().intValue()))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.hasWinner").value(false))
            .andExpect(jsonPath("$.data.winningBidId").value(nullValue()))
            .andExpect(jsonPath("$.data.winningPrice").value(nullValue()))
            .andExpect(jsonPath("$.data.winnerAlias").value(nullValue()))
            .andExpect(jsonPath("$.data.orderId").value(nullValue()))
            .andExpect(jsonPath("$.data.orderStatus").value(nullValue()))
            .andExpect(jsonPath("$.data.totalBids").value(5))
            .andExpect(jsonPath("$.data.totalBidders").value(2));

        // Phiên FINISHED có auction_result + orders
        Product finishedProduct = createProduct(sellerA, "Tượng đồng đã đấu giá xong", "APPROVED", null);
        Auction finishedAuction = createAuctionEntity(
            finishedProduct,
            "FINISHED",
            new BigDecimal("10000000.00"),
            new BigDecimal("12000000.00"),
            new BigDecimal("500000.00"),
            Instant.now().minus(10, ChronoUnit.DAYS),
            Instant.now().minus(2, ChronoUnit.DAYS)
        );
        addParticipation(finishedAuction.getId(), bidder1.getId());
        addParticipation(finishedAuction.getId(), bidder2.getId());
        addBid(finishedAuction.getId(), bidder1.getId(), new BigDecimal("11000000.00"), baseTime, "VALID");
        Bid winningBid = addBid(
            finishedAuction.getId(),
            bidder2.getId(),
            new BigDecimal("13500000.00"),
            baseTime.plus(1, ChronoUnit.HOURS),
            "VALID"
        );

        AuctionResult result = new AuctionResult();
        result.setAuctionId(finishedAuction.getId());
        result.setWinningBidId(winningBid.getId());
        auctionResultRepository.saveAndFlush(result);

        AuctionOrder order = new AuctionOrder();
        order.setAuctionId(finishedAuction.getId());
        order.setOrderStatus("PAID");
        order = auctionOrderRepository.saveAndFlush(order);

        String resultResp = mockMvc
            .perform(get("/api/seller/auctions/{auctionId}/result", finishedAuction.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.auctionId").value(finishedAuction.getId().intValue()))
            .andExpect(jsonPath("$.data.status").value("FINISHED"))
            .andExpect(jsonPath("$.data.hasWinner").value(true))
            .andExpect(jsonPath("$.data.winningBidId").value(winningBid.getId().intValue()))
            .andExpect(jsonPath("$.data.winnerAlias").value(SellerAuctionService.formatBidderAlias(bidder2.getId())))
            .andExpect(jsonPath("$.data.orderId").value(order.getId().intValue()))
            .andExpect(jsonPath("$.data.orderStatus").value("PAID"))
            .andExpect(jsonPath("$.data.totalBids").value(2))
            .andExpect(jsonPath("$.data.totalBidders").value(2))
            .andReturn()
            .getResponse()
            .getContentAsString();

        Map<String, Object> resultData = (Map<String, Object>) om.readValue(resultResp, Map.class).get("data");
        assertThat(new BigDecimal(String.valueOf(resultData.get("winningPrice")))).isEqualByComparingTo("13500000.00");
        assertThat(resultResp).doesNotContain(bidder2.getEmail()).doesNotContain(bidder2.getLogin());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void sellerACannotAccessSellerBAuctionsOrProducts() throws Exception {
        Product sellerBProduct = createProduct(sellerB, "Sản phẩm của Seller B", "APPROVED", null);
        Instant start = Instant.now().plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant end = start.plus(3, ChronoUnit.DAYS);

        Auction sellerBAuction = createAuctionEntity(
            sellerBProduct,
            "DRAFT",
            new BigDecimal("5000000.00"),
            null,
            new BigDecimal("200000.00"),
            start,
            end
        );

        // Danh sách của Seller A không chứa phiên của Seller B
        mockMvc.perform(get("/api/seller/auctions")).andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));

        // Tạo phiên trên sản phẩm của Seller B -> 403
        SellerAuctionCreateRequestDTO createReq = new SellerAuctionCreateRequestDTO();
        createReq.setProductId(sellerBProduct.getId());
        createReq.setStartingPrice(new BigDecimal("5000000.00"));
        createReq.setBidIncrement(new BigDecimal("200000.00"));
        createReq.setStartAt(start);
        createReq.setEndAt(end);
        mockMvc
            .perform(post("/api/seller/auctions").contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsBytes(createReq)))
            .andExpect(status().isForbidden());

        // Xem chi tiết, sửa, gửi duyệt, xóa, xem kết quả, xem bids phiên của Seller B -> 403
        mockMvc.perform(get("/api/seller/auctions/{auctionId}", sellerBAuction.getId())).andExpect(status().isForbidden());

        SellerAuctionUpdateRequestDTO updateReq = new SellerAuctionUpdateRequestDTO();
        updateReq.setStartingPrice(new BigDecimal("6000000.00"));
        updateReq.setBidIncrement(new BigDecimal("200000.00"));
        updateReq.setStartAt(start);
        updateReq.setEndAt(end);
        mockMvc
            .perform(
                put("/api/seller/auctions/{auctionId}", sellerBAuction.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(om.writeValueAsBytes(updateReq))
            )
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/seller/auctions/{auctionId}/submit", sellerBAuction.getId())).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/seller/auctions/{auctionId}", sellerBAuction.getId())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/seller/auctions/{auctionId}/result", sellerBAuction.getId())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/auctions/{auctionId}/bids", sellerBAuction.getId())).andExpect(status().isForbidden());

        // Không tồn tại -> 404
        mockMvc.perform(get("/api/seller/auctions/{auctionId}", 999999L)).andExpect(status().isNotFound());
    }

    @Test
    @Transactional
    @WithMockUser(username = BIDDER_1_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void bidderCannotAccessSellerAuctionsOrBidsReturnsForbidden() throws Exception {
        Product product = createProduct(sellerA, "Sản phẩm kiểm thử quyền bidder", "APPROVED", null);
        Auction auction = createAuctionEntity(
            product,
            "ACTIVE",
            new BigDecimal("5000000.00"),
            null,
            new BigDecimal("200000.00"),
            Instant.now().minus(1, ChronoUnit.DAYS),
            Instant.now().plus(2, ChronoUnit.DAYS)
        );

        mockMvc.perform(get("/api/seller/auctions")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/auctions/{auctionId}/bids", auction.getId())).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    @WithMockUser(username = ADMIN_LOGIN, authorities = AuthoritiesConstants.AUCTION_ADMIN)
    void auctionAdminCanViewAnyAuctionBids() throws Exception {
        Product product = createProduct(sellerA, "Sản phẩm kiểm thử quyền Auction Admin", "APPROVED", null);
        Auction auction = createAuctionEntity(
            product,
            "ACTIVE",
            new BigDecimal("5000000.00"),
            null,
            new BigDecimal("200000.00"),
            Instant.now().minus(1, ChronoUnit.DAYS),
            Instant.now().plus(2, ChronoUnit.DAYS)
        );
        addParticipation(auction.getId(), bidder1.getId());
        addBid(auction.getId(), bidder1.getId(), new BigDecimal("5500000.00"), Instant.now().minus(1, ChronoUnit.HOURS), "VALID");

        mockMvc
            .perform(get("/api/auctions/{auctionId}/bids", auction.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.summary.bidCount").value(1));
    }

    @Test
    @Transactional
    void unauthenticatedCannotAccessSellerAuctionsOrBidsReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/seller/auctions")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/auctions/{auctionId}/bids", 1L)).andExpect(status().isUnauthorized());
    }
}
