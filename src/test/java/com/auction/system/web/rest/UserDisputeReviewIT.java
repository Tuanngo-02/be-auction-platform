package com.auction.system.web.rest;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.ComplaintNotificationFormat;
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

/**
 * Integration tests for user-side refunds, order reviews and complaints (TASK-007).
 */
@AutoConfigureMockMvc
@IntegrationTest
class UserDisputeReviewIT {

    private static final String SELLER_LOGIN = "seller_dr_it";
    private static final String BUYER_LOGIN = "buyer_dr_it";
    private static final String OTHER_LOGIN = "other_dr_it";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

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
    private RefundRepository refundRepository;

    @Autowired
    private ComplaintRepository complaintRepository;

    @Autowired
    private DisputeRepository disputeRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    private User seller;
    private User buyer;
    private User other;
    private Auction auction;
    private AuctionOrder order;
    private Payment payment;

    @BeforeEach
    void initData() {
        seller = createUser(SELLER_LOGIN);
        buyer = createUser(BUYER_LOGIN);
        other = createUser(OTHER_LOGIN);

        Category category = new Category();
        category.setCategoryName("Danh mục DR IT " + RandomStringUtils.insecure().nextAlphanumeric(6));
        category = categoryRepository.saveAndFlush(category);

        Product product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(category.getId());
        product.setProductInformation("Sản phẩm kiểm thử khiếu nại và đánh giá");
        product.setCondition("NEW");
        product.setApprovalStatus("APPROVED");
        product.setCreatedAt(Instant.now().minus(10, ChronoUnit.DAYS));
        product = productRepository.saveAndFlush(product);

        auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(new BigDecimal("1000000.00"));
        auction.setBidIncrement(new BigDecimal("100000.00"));
        auction.setStartAt(Instant.now().minus(5, ChronoUnit.DAYS));
        auction.setEndAt(Instant.now().minus(4, ChronoUnit.DAYS));
        auction.setStatus("FINISHED");
        auction = auctionRepository.saveAndFlush(auction);

        AuctionParticipation participation = new AuctionParticipation();
        participation.setAuctionId(auction.getId());
        participation.setBidderId(buyer.getId());
        participation.setEligibilityStatus("ELIGIBLE");
        auctionParticipationRepository.saveAndFlush(participation);

        Bid bid = new Bid();
        bid.setAuctionId(auction.getId());
        bid.setBidderId(buyer.getId());
        bid.setBidAmount(new BigDecimal("1500000.00"));
        bid.setPlacedAt(Instant.now().minus(4, ChronoUnit.DAYS).minus(1, ChronoUnit.HOURS));
        bid.setValidityStatus("VALID");
        bid = bidRepository.saveAndFlush(bid);

        AuctionResult result = new AuctionResult();
        result.setAuctionId(auction.getId());
        result.setWinningBidId(bid.getId());
        auctionResultRepository.saveAndFlush(result);

        order = new AuctionOrder();
        order.setAuctionId(auction.getId());
        order.setOrderStatus("COMPLETED");
        order.setCreatedAt(Instant.now().minus(4, ChronoUnit.DAYS));
        order = auctionOrderRepository.saveAndFlush(order);

        payment = new Payment();
        payment.setOrderId(order.getId());
        payment.setAmount(new BigDecimal("1500000.00"));
        payment.setPaymentStatus("COMPLETED");
        payment.setCreatedAt(Instant.now().minus(3, ChronoUnit.DAYS));
        payment = paymentRepository.saveAndFlush(payment);
    }

    private User createUser(String login) {
        User user = new User();
        user.setLogin(login);
        user.setEmail(login + "@example.com");
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setFullName(login);
        user.setFirstName(login);
        user.setLastName("Test");
        user.setLangKey("vi");
        return userRepository.saveAndFlush(user);
    }

    @Test
    @Transactional
    @WithMockUser(username = BUYER_LOGIN, authorities = "ROLE_BIDDER")
    void createAndListAndViewComplaint() throws Exception {
        String body =
            "{\"complaintType\":\"ORDER_INCIDENT\",\"orderId\":" +
            order.getId() +
            ",\"auctionId\":" +
            auction.getId() +
            ",\"complaintContent\":\"Sản phẩm nhận được không đúng mô tả\"}";
        mockMvc
            .perform(post("/api/complaints").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.status").value("PENDING"));

        Complaint created = complaintRepository.findByRequesterIdOrderByCreatedAtDescIdDesc(buyer.getId()).get(0);

        Notification response = new Notification();
        response.setRecipientId(buyer.getId());
        response.setNotificationType(ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE);
        response.setContent(ComplaintNotificationFormat.format(created.getId(), "Đang xác minh với người bán"));
        response.setIsRead(false);
        response.setCreatedAt(Instant.now());
        notificationRepository.saveAndFlush(response);

        mockMvc
            .perform(get("/api/me/complaints"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].status").value("PENDING"))
            .andExpect(jsonPath("$.data.items[0].hasNewResponse").value(true));

        mockMvc
            .perform(get("/api/complaints/{id}", created.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.orderId").value(order.getId()))
            .andExpect(jsonPath("$.data.responses", hasSize(1)))
            .andExpect(jsonPath("$.data.responses[0].content").value("Đang xác minh với người bán"))
            .andExpect(jsonPath("$.data.dispute").doesNotExist());
    }

    @Test
    @Transactional
    @WithMockUser(username = BUYER_LOGIN, authorities = "ROLE_BIDDER")
    void complaintStatusIsDerivedFromAssignmentAndDispute() throws Exception {
        Complaint assigned = saveComplaint(buyer.getId(), seller.getId());
        Complaint resolved = saveComplaint(buyer.getId(), seller.getId());
        Dispute dispute = new Dispute();
        dispute.setComplaintId(resolved.getId());
        dispute.setSupportAdminId(seller.getId());
        dispute.setResolution("Đã hoàn tiền 100% cho người mua");
        dispute.setCreatedAt(Instant.now());
        disputeRepository.saveAndFlush(dispute);

        mockMvc
            .perform(get("/api/me/complaints").param("status", "RESOLVED"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].complaintId").value(resolved.getId()));
        mockMvc
            .perform(get("/api/complaints/{id}", assigned.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
    }

    @Test
    @Transactional
    @WithMockUser(username = OTHER_LOGIN, authorities = "ROLE_BIDDER")
    void complaintOfAnotherUserIsForbiddenAndUnrelatedOrderRejected() throws Exception {
        Complaint complaint = saveComplaint(buyer.getId(), null);
        mockMvc.perform(get("/api/complaints/{id}", complaint.getId())).andExpect(status().isForbidden());

        String body =
            "{\"complaintType\":\"GENERAL\",\"orderId\":" + order.getId() + ",\"complaintContent\":\"Tôi muốn khiếu nại đơn này\"}";
        mockMvc.perform(post("/api/complaints").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    @WithMockUser(username = BUYER_LOGIN, authorities = "ROLE_BIDDER")
    void invalidComplaintTypeIsRejected() throws Exception {
        String body = "{\"complaintType\":\"OTHER\",\"complaintContent\":\"Nội dung khiếu nại hợp lệ\"}";
        mockMvc.perform(post("/api/complaints").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    @WithMockUser(username = BUYER_LOGIN, authorities = "ROLE_BIDDER")
    void buyerCanReviewOnceAfterCompletion() throws Exception {
        mockMvc
            .perform(get("/api/orders/{id}/reviews/me", order.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.canReview").value(true))
            .andExpect(jsonPath("$.data.counterpart.role").value("SELLER"));

        String body = "{\"rating\":5,\"reviewContent\":\"Giao dịch nhanh, đúng mô tả\"}";
        mockMvc
            .perform(post("/api/orders/{id}/reviews", order.getId()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.rating").value(5));

        mockMvc
            .perform(post("/api/orders/{id}/reviews", order.getId()).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());

        mockMvc
            .perform(get("/api/orders/{id}/reviews/me", order.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.canReview").value(false))
            .andExpect(jsonPath("$.data.review.rating").value(5));
    }

    @Test
    @Transactional
    @WithMockUser(username = OTHER_LOGIN, authorities = "ROLE_BIDDER")
    void nonPartyCannotReview() throws Exception {
        mockMvc.perform(get("/api/orders/{id}/reviews/me", order.getId())).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    @WithMockUser(username = BUYER_LOGIN, authorities = "ROLE_BIDDER")
    void refundsAreVisibleOnlyToTransactionParties() throws Exception {
        Refund refund = new Refund();
        refund.setPaymentId(payment.getId());
        refund.setAmount(new BigDecimal("500000.00"));
        refund.setCreatedAt(Instant.now());
        refund = refundRepository.saveAndFlush(refund);

        mockMvc
            .perform(get("/api/me/refunds"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].orderId").value(order.getId()))
            .andExpect(jsonPath("$.data.items[0].requestedAmount").value(500000.0));

        mockMvc.perform(get("/api/me/refunds/{id}", refund.getId())).andExpect(status().isOk());
    }

    @Test
    @Transactional
    @WithMockUser(username = OTHER_LOGIN, authorities = "ROLE_BIDDER")
    void refundOfAnotherUserIsHidden() throws Exception {
        Refund refund = new Refund();
        refund.setPaymentId(payment.getId());
        refund.setAmount(new BigDecimal("500000.00"));
        refund.setCreatedAt(Instant.now());
        refund = refundRepository.saveAndFlush(refund);

        mockMvc
            .perform(get("/api/me/refunds"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items", hasSize(0)));
        int statusCode = mockMvc.perform(get("/api/me/refunds/{id}", refund.getId())).andReturn().getResponse().getStatus();
        org.assertj.core.api.Assertions.assertThat(statusCode).isIn(403, 404);
    }

    private Complaint saveComplaint(Long requesterId, Long supportAdminId) {
        Complaint complaint = new Complaint();
        complaint.setRequesterId(requesterId);
        complaint.setSupportAdminId(supportAdminId);
        complaint.setOrderId(order.getId());
        complaint.setAuctionId(auction.getId());
        complaint.setComplaintContent("Khiếu nại kiểm thử trạng thái suy ra");
        complaint.setCreatedAt(Instant.now());
        return complaintRepository.saveAndFlush(complaint);
    }
}
