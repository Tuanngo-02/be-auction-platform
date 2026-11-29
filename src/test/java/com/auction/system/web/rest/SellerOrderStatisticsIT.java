package com.auction.system.web.rest;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.service.SellerAuctionService;
import java.math.BigDecimal;
import java.time.Instant;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * Integration tests for {@link SellerOrderController} and {@link SellerStatisticsController}.
 */
@AutoConfigureMockMvc
@IntegrationTest
class SellerOrderStatisticsIT {

    private static final String SELLER_A_LOGIN = "seller_a_ord_it";
    private static final String SELLER_B_LOGIN = "seller_b_ord_it";
    private static final String BIDDER_1_LOGIN = "bidder_1_ord_it";
    private static final String BIDDER_2_LOGIN = "bidder_2_ord_it";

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

    @Autowired
    private AuctionParticipationRepository auctionParticipationRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private AuctionResultRepository auctionResultRepository;

    @Autowired
    private AuctionOrderRepository auctionOrderRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private ShipmentRepository shipmentRepository;

    @Autowired
    private AddressRepository addressRepository;

    private User sellerA;
    private User sellerB;
    private User bidder1;
    private User bidder2;
    private Category category;
    private Address bidder1Address;

    @BeforeEach
    void initData() {
        sellerA = createUser(SELLER_A_LOGIN, "seller_a_ord_it@example.com", "Seller A");
        sellerB = createUser(SELLER_B_LOGIN, "seller_b_ord_it@example.com", "Seller B");
        bidder1 = createUser(BIDDER_1_LOGIN, "bidder_1_ord_it@example.com", "Bidder One");
        bidder2 = createUser(BIDDER_2_LOGIN, "bidder_2_ord_it@example.com", "Bidder Two");

        category = new Category();
        category.setCategoryName("Danh mục đơn hàng IT " + RandomStringUtils.insecure().nextAlphanumeric(6));
        category = categoryRepository.saveAndFlush(category);

        bidder1Address = new Address();
        bidder1Address.setUserId(bidder1.getId());
        bidder1Address.setAddressText("100 Lê Duẩn, Quận Hải Châu, Đà Nẵng");
        bidder1Address.setIsDefault(true);
        bidder1Address.setCreatedBy("system");
        bidder1Address = addressRepository.saveAndFlush(bidder1Address);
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

    private Product createProduct(User seller, String info, String approvalStatus, Instant createdAt, String imageUrl) {
        Product product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(category.getId());
        product.setProductInformation(info);
        product.setCondition("LIKE_NEW");
        product.setApprovalStatus(approvalStatus);
        product.setCreatedAt(createdAt);
        product = productRepository.saveAndFlush(product);

        if (imageUrl != null) {
            ProductImage image = new ProductImage();
            image.setProductId(product.getId());
            image.setImageUrl(imageUrl);
            productImageRepository.saveAndFlush(image);
        }
        return product;
    }

    private Auction createAuction(Product product, String status, Instant startAt, Instant endAt) {
        Auction auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(new BigDecimal("10000000.00"));
        auction.setReservePrice(new BigDecimal("12000000.00"));
        auction.setBidIncrement(new BigDecimal("500000.00"));
        auction.setStartAt(startAt);
        auction.setEndAt(endAt);
        auction.setStatus(status);
        return auctionRepository.saveAndFlush(auction);
    }

    private Bid createWinningBidAndResult(Auction auction, User bidder, BigDecimal amount, Instant placedAt) {
        AuctionParticipation participation = new AuctionParticipation();
        participation.setAuctionId(auction.getId());
        participation.setBidderId(bidder.getId());
        participation.setEligibilityStatus("ELIGIBLE");
        auctionParticipationRepository.saveAndFlush(participation);

        Bid bid = new Bid();
        bid.setAuctionId(auction.getId());
        bid.setBidderId(bidder.getId());
        bid.setBidAmount(amount);
        bid.setPlacedAt(placedAt);
        bid.setValidityStatus("VALID");
        bid = bidRepository.saveAndFlush(bid);

        AuctionResult result = new AuctionResult();
        result.setAuctionId(auction.getId());
        result.setWinningBidId(bid.getId());
        auctionResultRepository.saveAndFlush(result);
        return bid;
    }

    private AuctionOrder createOrder(Auction auction, Long addressId, String orderStatus, Instant createdAt) {
        AuctionOrder order = new AuctionOrder();
        order.setAuctionId(auction.getId());
        order.setAddressId(addressId);
        order.setOrderStatus(orderStatus);
        order.setCreatedAt(createdAt);
        return auctionOrderRepository.saveAndFlush(order);
    }

    private Payment createPayment(AuctionOrder order, BigDecimal amount, String paymentStatus, Instant createdAt) {
        Payment payment = new Payment();
        payment.setOrderId(order.getId());
        payment.setAmount(amount);
        payment.setPaymentStatus(paymentStatus);
        payment.setCreatedAt(createdAt);
        return paymentRepository.saveAndFlush(payment);
    }

    private Shipment createShipment(AuctionOrder order, String deliveryStatus, Instant updatedAt) {
        Shipment shipment = new Shipment();
        shipment.setOrderId(order.getId());
        shipment.setDeliveryStatus(deliveryStatus);
        shipment.setUpdatedAt(updatedAt);
        return shipmentRepository.saveAndFlush(shipment);
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void listSellerOrdersFiltersSortAndDerivedPaymentStatus() throws Exception {
        // Order 1 (older): COMPLETED, has FAILED then PAID payment -> latest paymentStatus = PAID
        Product p1 = createProduct(
            sellerA,
            "Đồng hồ Rolex Submariner Vintage",
            "APPROVED",
            Instant.parse("2026-11-01T08:00:00Z"),
            "/api/files/rolex-order.png"
        );
        Auction a1 = createAuction(p1, "FINISHED", Instant.parse("2026-11-02T08:00:00Z"), Instant.parse("2026-11-05T18:00:00Z"));
        createWinningBidAndResult(a1, bidder1, new BigDecimal("25000000.00"), Instant.parse("2026-11-05T17:50:00Z"));
        AuctionOrder o1 = createOrder(a1, bidder1Address.getId(), "COMPLETED", Instant.parse("2026-11-05T18:10:00Z"));
        createPayment(o1, new BigDecimal("25000000.00"), "FAILED", Instant.parse("2026-11-05T18:30:00Z"));
        createPayment(o1, new BigDecimal("25000000.00"), "PAID", Instant.parse("2026-11-05T19:00:00Z"));

        // Order 2 (newer): PENDING_PAYMENT, no payment -> paymentStatus = UNPAID
        Product p2 = createProduct(
            sellerA,
            "Bình gốm cổ Bát Tràng men rạn",
            "APPROVED",
            Instant.parse("2026-11-10T08:00:00Z"),
            "/api/files/gom-order.png"
        );
        Auction a2 = createAuction(p2, "FINISHED", Instant.parse("2026-11-11T08:00:00Z"), Instant.parse("2026-11-14T18:00:00Z"));
        createWinningBidAndResult(a2, bidder2, new BigDecimal("12000000.00"), Instant.parse("2026-11-14T17:40:00Z"));
        AuctionOrder o2 = createOrder(a2, null, "PENDING_PAYMENT", Instant.parse("2026-11-14T18:10:00Z"));

        // Order of Seller B (must NOT appear)
        Product pOther = createProduct(
            sellerB,
            "Sản phẩm của Seller B",
            "APPROVED",
            Instant.parse("2026-11-12T08:00:00Z"),
            "/api/files/other.png"
        );
        Auction aOther = createAuction(pOther, "FINISHED", Instant.parse("2026-11-12T09:00:00Z"), Instant.parse("2026-11-15T18:00:00Z"));
        createWinningBidAndResult(aOther, bidder1, new BigDecimal("99000000.00"), Instant.parse("2026-11-15T17:50:00Z"));
        createOrder(aOther, bidder1Address.getId(), "COMPLETED", Instant.parse("2026-11-15T18:10:00Z"));

        // 1. List all orders for Seller A -> sorted created_at desc (o2 first, then o1)
        mockMvc
            .perform(get("/api/seller/orders").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.items", hasSize(2)))
            .andExpect(jsonPath("$.data.items[0].orderId").value(o2.getId()))
            .andExpect(jsonPath("$.data.items[0].auctionId").value(a2.getId()))
            .andExpect(jsonPath("$.data.items[0].productId").value(p2.getId()))
            .andExpect(jsonPath("$.data.items[0].thumbnailUrl").value("/api/files/gom-order.png"))
            .andExpect(jsonPath("$.data.items[0].winningPrice").value(12000000.00))
            .andExpect(jsonPath("$.data.items[0].buyerAlias").value(SellerAuctionService.formatBidderAlias(bidder2.getId())))
            .andExpect(jsonPath("$.data.items[0].orderStatus").value("PENDING_PAYMENT"))
            .andExpect(jsonPath("$.data.items[0].paymentStatus").value("UNPAID"))
            .andExpect(jsonPath("$.data.items[1].orderId").value(o1.getId()))
            .andExpect(jsonPath("$.data.items[1].paymentStatus").value("PAID"))
            .andExpect(jsonPath("$.data.items[1].buyerAlias").value(SellerAuctionService.formatBidderAlias(bidder1.getId())));

        // 2. Filter by paymentStatus=UNPAID (derived)
        mockMvc
            .perform(get("/api/seller/orders").param("paymentStatus", "UNPAID").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].orderId").value(o2.getId()));

        // 3. Filter by orderStatus=COMPLETED & keyword=rolex
        mockMvc
            .perform(
                get("/api/seller/orders").param("orderStatus", "COMPLETED").param("keyword", "rolex").accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items[0].orderId").value(o1.getId()));
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void getOrderDetailReturnsFullStructureAndTimeline() throws Exception {
        Product p = createProduct(
            sellerA,
            "Máy ảnh Leica Q3 Chính Hãng",
            "APPROVED",
            Instant.parse("2026-11-01T08:00:00Z"),
            "/api/files/leica-q3.png"
        );
        Auction a = createAuction(p, "FINISHED", Instant.parse("2026-11-02T08:00:00Z"), Instant.parse("2026-11-06T18:00:00Z"));
        createWinningBidAndResult(a, bidder1, new BigDecimal("45000000.00"), Instant.parse("2026-11-06T17:45:00Z"));
        AuctionOrder order = createOrder(a, bidder1Address.getId(), "COMPLETED", Instant.parse("2026-11-06T18:10:00Z"));
        Payment payment = createPayment(order, new BigDecimal("45000000.00"), "COMPLETED", Instant.parse("2026-11-06T19:00:00Z"));
        Shipment shipment = createShipment(order, "DELIVERED", Instant.parse("2026-11-09T14:00:00Z"));

        mockMvc
            .perform(get("/api/seller/orders/{orderId}", order.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.orderId").value(order.getId()))
            .andExpect(jsonPath("$.data.auctionId").value(a.getId()))
            .andExpect(jsonPath("$.data.orderStatus").value("COMPLETED"))
            .andExpect(jsonPath("$.data.paymentStatus").value("COMPLETED"))
            .andExpect(jsonPath("$.data.winningPrice").value(45000000.00))
            .andExpect(jsonPath("$.data.product.productId").value(p.getId()))
            .andExpect(jsonPath("$.data.product.productInformation").value("Máy ảnh Leica Q3 Chính Hãng"))
            .andExpect(jsonPath("$.data.product.categoryName").value(category.getCategoryName()))
            .andExpect(jsonPath("$.data.product.condition").value("LIKE_NEW"))
            .andExpect(jsonPath("$.data.product.images", hasSize(1)))
            .andExpect(jsonPath("$.data.product.images[0].imageUrl").value("/api/files/leica-q3.png"))
            .andExpect(jsonPath("$.data.buyer.alias").value(SellerAuctionService.formatBidderAlias(bidder1.getId())))
            .andExpect(jsonPath("$.data.shippingAddress.addressText").value("100 Lê Duẩn, Quận Hải Châu, Đà Nẵng"))
            .andExpect(jsonPath("$.data.payments", hasSize(1)))
            .andExpect(jsonPath("$.data.payments[0].paymentId").value(payment.getId()))
            .andExpect(jsonPath("$.data.payments[0].amount").value(45000000.00))
            .andExpect(jsonPath("$.data.payments[0].paymentStatus").value("COMPLETED"))
            .andExpect(jsonPath("$.data.shipment.shipmentId").value(shipment.getId()))
            .andExpect(jsonPath("$.data.shipment.deliveryStatus").value("DELIVERED"))
            .andExpect(jsonPath("$.data.timeline", hasSize(3)))
            .andExpect(jsonPath("$.data.timeline[0].status").value("ORDER_CREATED"))
            .andExpect(jsonPath("$.data.timeline[1].status").value("PAYMENT_COMPLETED"))
            .andExpect(jsonPath("$.data.timeline[2].status").value("SHIPMENT_DELIVERED"));

        // Order without address, payment, or shipment -> nulls and UNPAID
        Product p2 = createProduct(sellerA, "Đồng hồ Seiko Presage", "APPROVED", Instant.parse("2026-11-10T08:00:00Z"), null);
        Auction a2 = createAuction(p2, "FINISHED", Instant.parse("2026-11-11T08:00:00Z"), Instant.parse("2026-11-15T18:00:00Z"));
        createWinningBidAndResult(a2, bidder2, new BigDecimal("11000000.00"), Instant.parse("2026-11-15T17:30:00Z"));
        AuctionOrder unpaidOrder = createOrder(a2, null, "PENDING_PAYMENT", Instant.parse("2026-11-15T18:05:00Z"));

        mockMvc
            .perform(get("/api/seller/orders/{orderId}", unpaidOrder.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.paymentStatus").value("UNPAID"))
            .andExpect(jsonPath("$.data.shippingAddress").value(nullValue()))
            .andExpect(jsonPath("$.data.shipment").value(nullValue()))
            .andExpect(jsonPath("$.data.payments", hasSize(0)))
            .andExpect(jsonPath("$.data.timeline", hasSize(1)))
            .andExpect(jsonPath("$.data.timeline[0].status").value("ORDER_CREATED"));
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void getOrderDetailOfAnotherSellerReturnsForbiddenAndNonExistentReturnsNotFound() throws Exception {
        Product pOther = createProduct(sellerB, "Sản phẩm Seller B", "APPROVED", Instant.parse("2026-11-05T08:00:00Z"), null);
        Auction aOther = createAuction(pOther, "FINISHED", Instant.parse("2026-11-06T08:00:00Z"), Instant.parse("2026-11-10T18:00:00Z"));
        createWinningBidAndResult(aOther, bidder1, new BigDecimal("20000000.00"), Instant.parse("2026-11-10T17:00:00Z"));
        AuctionOrder otherOrder = createOrder(aOther, bidder1Address.getId(), "PAID", Instant.parse("2026-11-10T18:05:00Z"));

        mockMvc
            .perform(get("/api/seller/orders/{orderId}", otherOrder.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/seller/orders/{orderId}", 99999999L).accept(MediaType.APPLICATION_JSON)).andExpect(status().isNotFound());
    }

    @Test
    @Transactional
    @WithMockUser(username = BIDDER_1_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void nonSellerCannotAccessSellerOrdersOrStatistics() throws Exception {
        mockMvc.perform(get("/api/seller/orders").accept(MediaType.APPLICATION_JSON)).andExpect(status().isForbidden());

        mockMvc
            .perform(
                get("/api/seller/statistics")
                    .param("fromDate", "2026-11-01")
                    .param("toDate", "2026-11-30")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    @WithMockUser(username = SELLER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void getStatisticsValidatesDateParametersAndComputesMetricsCorrectly() throws Exception {
        // Missing params -> 400
        mockMvc.perform(get("/api/seller/statistics").accept(MediaType.APPLICATION_JSON)).andExpect(status().isBadRequest());
        mockMvc
            .perform(get("/api/seller/statistics").param("fromDate", "2026-11-01").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest());
        // Invalid format -> 400
        mockMvc
            .perform(
                get("/api/seller/statistics")
                    .param("fromDate", "01-11-2026")
                    .param("toDate", "2026-11-30")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isBadRequest());
        // fromDate > toDate -> 400
        mockMvc
            .perform(
                get("/api/seller/statistics")
                    .param("fromDate", "2026-12-01")
                    .param("toDate", "2026-11-30")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isBadRequest());
        // > 366 days -> 400
        mockMvc
            .perform(
                get("/api/seller/statistics")
                    .param("fromDate", "2025-01-01")
                    .param("toDate", "2026-01-02")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isBadRequest());

        // Seed data for Seller A in November 2026:
        // Products in range: 4 total (3 APPROVED, 1 PENDING)
        Product p1 = createProduct(sellerA, "SP 1 Đồng hồ cao cấp", "APPROVED", Instant.parse("2026-11-02T08:00:00Z"), null);
        Product p2 = createProduct(sellerA, "SP 2 Tranh cổ", "APPROVED", Instant.parse("2026-11-05T08:00:00Z"), null);
        Product p3 = createProduct(sellerA, "SP 3 Không người thắng", "APPROVED", Instant.parse("2026-11-08T08:00:00Z"), null);
        createProduct(sellerA, "SP 4 Chờ duyệt", "PENDING", Instant.parse("2026-11-12T08:00:00Z"), null);
        // Out-of-range product (October 2026) -> must NOT count
        createProduct(sellerA, "SP ngoài khoảng", "APPROVED", Instant.parse("2026-10-15T08:00:00Z"), null);

        // Auctions started in range: 4 total (1 ACTIVE, 3 FINISHED)
        // Finished auctions ended in range: 3 total, 2 with winner -> successRate = 2/3 = 0.67
        Auction a1 = createAuction(p1, "FINISHED", Instant.parse("2026-11-03T08:00:00Z"), Instant.parse("2026-11-06T18:00:00Z"));
        createWinningBidAndResult(a1, bidder1, new BigDecimal("30000000.00"), Instant.parse("2026-11-06T17:00:00Z"));
        AuctionOrder o1 = createOrder(a1, bidder1Address.getId(), "COMPLETED", Instant.parse("2026-11-06T18:10:00Z"));
        createPayment(o1, new BigDecimal("30000000.00"), "COMPLETED", Instant.parse("2026-11-06T19:00:00Z"));

        Auction a2 = createAuction(p2, "FINISHED", Instant.parse("2026-11-06T08:00:00Z"), Instant.parse("2026-11-10T18:00:00Z"));
        createWinningBidAndResult(a2, bidder2, new BigDecimal("20000000.00"), Instant.parse("2026-11-10T17:00:00Z"));
        AuctionOrder o2 = createOrder(a2, bidder1Address.getId(), "PENDING_PAYMENT", Instant.parse("2026-11-10T18:10:00Z"));
        // PENDING payment must NOT count toward paidValue
        createPayment(o2, new BigDecimal("20000000.00"), "PENDING", Instant.parse("2026-11-10T18:30:00Z"));

        // Finished auction with NO winner
        createAuction(p3, "FINISHED", Instant.parse("2026-11-09T08:00:00Z"), Instant.parse("2026-11-15T18:00:00Z"));

        // Active auction started in range, ending in December
        createAuction(p3, "ACTIVE", Instant.parse("2026-11-20T08:00:00Z"), Instant.parse("2026-12-10T18:00:00Z"));

        // Another seller's data in range -> must NOT be counted
        Product pOther = createProduct(sellerB, "SP Seller B", "APPROVED", Instant.parse("2026-11-04T08:00:00Z"), null);
        Auction aOther = createAuction(pOther, "FINISHED", Instant.parse("2026-11-04T09:00:00Z"), Instant.parse("2026-11-07T18:00:00Z"));
        createWinningBidAndResult(aOther, bidder1, new BigDecimal("99000000.00"), Instant.parse("2026-11-07T17:00:00Z"));
        AuctionOrder oOther = createOrder(aOther, bidder1Address.getId(), "COMPLETED", Instant.parse("2026-11-07T18:10:00Z"));
        createPayment(oOther, new BigDecimal("99000000.00"), "PAID", Instant.parse("2026-11-07T19:00:00Z"));

        mockMvc
            .perform(
                get("/api/seller/statistics")
                    .param("fromDate", "2026-11-01")
                    .param("toDate", "2026-11-30")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalProducts").value(4))
            .andExpect(jsonPath("$.data.approvedProducts").value(3))
            .andExpect(jsonPath("$.data.totalAuctions").value(4))
            .andExpect(jsonPath("$.data.activeAuctions").value(1))
            .andExpect(jsonPath("$.data.finishedAuctions").value(3))
            .andExpect(jsonPath("$.data.auctionsWithWinner").value(2))
            .andExpect(jsonPath("$.data.totalOrders").value(2))
            .andExpect(jsonPath("$.data.completedOrders").value(1))
            .andExpect(jsonPath("$.data.totalOrderValue").value(50000000.00))
            .andExpect(jsonPath("$.data.paidValue").value(30000000.00))
            .andExpect(jsonPath("$.data.successRate").value(0.67))
            .andExpect(jsonPath("$.data.revenueByDay", hasSize(2)))
            .andExpect(jsonPath("$.data.revenueByDay[0].date").value("2026-11-06"))
            .andExpect(jsonPath("$.data.revenueByDay[0].orderValue").value(30000000.00))
            .andExpect(jsonPath("$.data.revenueByDay[0].orderCount").value(1))
            .andExpect(jsonPath("$.data.revenueByDay[1].date").value("2026-11-10"))
            .andExpect(jsonPath("$.data.revenueByDay[1].orderValue").value(20000000.00))
            .andExpect(jsonPath("$.data.revenueByDay[1].orderCount").value(1))
            .andExpect(jsonPath("$.data.auctionsByStatus", hasSize(2)))
            .andExpect(jsonPath("$.data.topProducts", hasSize(2)))
            .andExpect(jsonPath("$.data.topProducts[0].productId").value(p1.getId()))
            .andExpect(jsonPath("$.data.topProducts[0].winningPrice").value(30000000.00))
            .andExpect(jsonPath("$.data.topProducts[1].productId").value(p2.getId()))
            .andExpect(jsonPath("$.data.topProducts[1].winningPrice").value(20000000.00));

        // Empty range -> successRate = 0.00, no division by zero
        mockMvc
            .perform(
                get("/api/seller/statistics")
                    .param("fromDate", "2026-01-01")
                    .param("toDate", "2026-01-31")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.finishedAuctions").value(0))
            .andExpect(jsonPath("$.data.successRate").value(0.00))
            .andExpect(jsonPath("$.data.totalOrderValue").value(0.00))
            .andExpect(jsonPath("$.data.paidValue").value(0.00))
            .andExpect(jsonPath("$.data.revenueByDay", hasSize(0)))
            .andExpect(jsonPath("$.data.topProducts", hasSize(0)));
    }
}
