package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.service.AuctionLifecycleService;
import com.auction.system.service.BiddingService;
import com.auction.system.service.dto.PlaceBidMessageDTO;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Dòng tiền của người thắng qua luồng thật: khóa cọc → đặt giá (giữ tiền) → chốt phiên → OTP → thanh toán.
 * Không dùng @Transactional vì đặt giá và chốt phiên chạy trong giao dịch riêng; dữ liệu được dọn sau mỗi test.
 */
@IntegrationTest
@AutoConfigureMockMvc
// Pool mặc định của test là 1, không đủ cho placeBidRealtime (đọc ngoài giao dịch rồi mở giao dịch riêng).
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=5")
class WinnerPaymentFlowIT {

    private static final String WINNER = "winpay_winner_it";
    private static final String RIVAL = "winpay_rival_it";
    private static final String SELLER = "winpay_seller_it";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private AuthorityRepository authorities;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private AuctionRepository auctions;

    @Autowired
    private WalletRepository wallets;

    @Autowired
    private OtpVerificationRepository otps;

    @Autowired
    private BiddingService biddingService;

    @Autowired
    private AuctionLifecycleService lifecycleService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private Category category;

    @BeforeEach
    void setUp() {
        newUser(SELLER, AuthoritiesConstants.SELLER);
        newUser(WINNER, AuthoritiesConstants.BIDDER);
        newUser(RIVAL, AuthoritiesConstants.BIDDER);
        category = new Category();
        category.setCategoryName("Winner payment IT");
        category = categories.saveAndFlush(category);
    }

    @AfterEach
    void cleanUp() {
        transactionTemplate.executeWithoutResult(status -> deleteTestData());
    }

    private void deleteTestData() {
        String us = "(SELECT id FROM jhi_user WHERE login LIKE 'winpay_%')";
        String ws = "(SELECT id FROM wallet WHERE user_id IN " + us + ")";
        String ps = "(SELECT id FROM product WHERE seller_id IN " + us + ")";
        String as = "(SELECT id FROM auction WHERE product_id IN " + ps + ")";
        String os = "(SELECT id FROM orders WHERE auction_id IN " + as + ")";
        jdbc.update("DELETE FROM user_event WHERE auction_id IN " + as);
        jdbc.update("DELETE FROM wallet_transaction WHERE wallet_id IN " + ws);
        jdbc.update("DELETE FROM payment WHERE order_id IN " + os);
        jdbc.update("DELETE FROM orders WHERE auction_id IN " + as);
        jdbc.update("DELETE FROM auction_result WHERE auction_id IN " + as);
        jdbc.update("DELETE FROM bid WHERE auction_id IN " + as);
        jdbc.update("DELETE FROM deposit WHERE auction_id IN " + as);
        jdbc.update("DELETE FROM auction_participation WHERE auction_id IN " + as);
        jdbc.update("DELETE FROM auction WHERE product_id IN " + ps);
        jdbc.update("DELETE FROM product WHERE seller_id IN " + us);
        jdbc.update("DELETE FROM notification WHERE recipient_id IN " + us);
        jdbc.update("DELETE FROM wallet WHERE user_id IN " + us);
        jdbc.update("DELETE FROM otp_verification WHERE email LIKE 'winpay_%'");
        jdbc.update("DELETE FROM jhi_user_authority WHERE user_id IN " + us);
        jdbc.update("DELETE FROM jhi_user WHERE login LIKE 'winpay_%'");
        jdbc.update("DELETE FROM category WHERE id = ?", category.getId());
    }

    /** Lỗi 1: người thắng chỉ được trừ đúng một lần giá trúng, kể cả khi từng bị vượt giá rồi đặt lại. */
    @Test
    void walletPaymentChargesWinningPriceOnlyOnce() throws Exception {
        fund(WINNER, "10000000");
        fund(RIVAL, "10000000");
        Long auctionId = newAuction();
        join(WINNER, auctionId);
        join(RIVAL, auctionId);
        bid(WINNER, auctionId, "5000000");
        bid(RIVAL, auctionId, "5500000");
        bid(WINNER, auctionId, "5800000");
        bid(WINNER, auctionId, "6000000"); // tự nâng giá: chỉ giữ thêm phần chênh lệch
        assertThat(balance(WINNER)).isEqualByComparingTo("3500000");
        assertThat(balance(RIVAL)).isEqualByComparingTo("9500000");
        assertBidHold(6_000_000);

        pay(close(auctionId), "WALLET");

        assertThat(balance(WINNER)).isEqualByComparingTo("4000000");
        assertBidHold(0);
    }

    /** Thanh toán phiên này không được giải phóng tiền đang giữ ở phiên khác còn chạy. */
    @Test
    void walletPaymentKeepsHoldOfOtherAuctions() throws Exception {
        fund(WINNER, "20000000");
        Long won = newAuction();
        Long running = newAuction();
        join(WINNER, won);
        join(WINNER, running);
        bid(WINNER, won, "6000000");
        bid(WINNER, running, "7000000");

        pay(close(won), "WALLET");

        // 20tr - 6tr (đơn đã trả) - 7tr (đang giữ) - 0,5tr (cọc phiên còn chạy)
        assertThat(balance(WINNER)).isEqualByComparingTo("6500000");
        assertBidHold(7_000_000);
    }

    /** Lỗi 2: trả qua cổng ngoài thì tiền giữ giá phải được trả lại ví, không treo mãi. */
    @Test
    void externalGatewayPaymentReleasesBidHold() throws Exception {
        fund(WINNER, "10000000");
        Long auctionId = newAuction();
        join(WINNER, auctionId);
        bid(WINNER, auctionId, "6000000");

        pay(close(auctionId), "SANDBOX");

        // Chỉ mất tiền cọc (đã khấu trừ vào đơn); 5,5tr còn lại trả qua cổng.
        assertThat(balance(WINNER)).isEqualByComparingTo("9500000");
        assertBidHold(0);
    }

    /** Lỗi 3: ví chỉ đủ đúng giá trúng (đã bị giữ hết) vẫn phải lấy được OTP và thanh toán được. */
    @Test
    void winnerWithExactlyEnoughMoneyCanPay() throws Exception {
        fund(WINNER, "6500000");
        Long auctionId = newAuction();
        join(WINNER, auctionId);
        bid(WINNER, auctionId, "6000000");
        assertThat(balance(WINNER)).isEqualByComparingTo("0");
        Long orderId = close(auctionId);

        mvc.perform(as(WINNER, get("/api/orders/{id}/payments/summary", orderId)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.payableAmount").value(5_500_000))
            .andExpect(jsonPath("$.data.availableBalance").value(0))
            .andExpect(jsonPath("$.data.heldBidAmount").value(6_000_000))
            .andExpect(jsonPath("$.data.spendableBalance").value(6_000_000));

        pay(orderId, "WALLET");

        assertThat(balance(WINNER)).isEqualByComparingTo("500000");
        assertBidHold(0);
    }

    private void newUser(String login, String role) {
        User u = new User();
        u.setLogin(login);
        u.setEmail(login + "@auctionhub.vn");
        u.setPassword("x".repeat(60));
        u.setActivated(true);
        u.setAuthorities(Set.of(authorities.findById(role).orElseThrow()));
        users.saveAndFlush(u);
    }

    private void fund(String login, String amount) {
        Long userId = users.findOneByLogin(login).orElseThrow().getId();
        Wallet w = wallets.findByUserId(userId).orElseGet(Wallet::new);
        w.setUserId(userId);
        w.setCoinBalance(new BigDecimal(amount));
        wallets.saveAndFlush(w);
    }

    private BigDecimal balance(String login) {
        return wallets.findByUserId(users.findOneByLogin(login).orElseThrow().getId()).orElseThrow().getCoinBalance();
    }

    /** Phiên giá khởi điểm 5.000.000, bước giá 200.000 → cọc 500.000. */
    private Long newAuction() {
        Product p = new Product();
        p.setSellerId(users.findOneByLogin(SELLER).orElseThrow().getId());
        p.setCategoryId(category.getId());
        p.setProductInformation("Winner payment IT product");
        p.setApprovalStatus("APPROVED");
        p = products.saveAndFlush(p);
        Auction a = new Auction();
        a.setProductId(p.getId());
        a.setStartingPrice(new BigDecimal("5000000"));
        a.setBidIncrement(new BigDecimal("200000"));
        a.setStartAt(Instant.now().minus(1, ChronoUnit.HOURS));
        a.setEndAt(Instant.now().plus(2, ChronoUnit.HOURS));
        a.setStatus("ACTIVE");
        return auctions.saveAndFlush(a).getId();
    }

    private MockHttpServletRequestBuilder as(String login, MockHttpServletRequestBuilder request) {
        return request.with(user(login).authorities(() -> AuthoritiesConstants.BIDDER)).contentType(MediaType.APPLICATION_JSON);
    }

    private void join(String login, Long auctionId) throws Exception {
        mvc.perform(as(login, post("/api/auctions/{id}/register", auctionId)).content("{\"agreedToTerms\":true}")).andExpect(
            status().isOk()
        );
        mvc.perform(as(login, post("/api/auctions/{id}/deposit", auctionId)).content("{\"amount\":500000}")).andExpect(status().isOk());
    }

    private void bid(String login, Long auctionId, String amount) {
        PlaceBidMessageDTO message = new PlaceBidMessageDTO();
        message.setBidAmount(new BigDecimal(amount));
        biddingService.placeBidRealtime(auctionId, new UsernamePasswordAuthenticationToken(login, "x"), message);
    }

    /** Chốt phiên và trả về id đơn hàng của người thắng. */
    private Long close(Long auctionId) {
        assertThat(lifecycleService.closeAuctionWithLock(auctionId, Instant.now().plus(3, ChronoUnit.HOURS))).isTrue();
        return jdbc.queryForObject("SELECT id FROM orders WHERE auction_id = ?", Long.class, auctionId);
    }

    private void pay(Long orderId, String method) throws Exception {
        String body = "{\"paymentMethod\":\"" + method + "\"}";
        mvc.perform(as(WINNER, post("/api/orders/{id}/payments/request-otp", orderId)).content(body)).andExpect(status().isOk());
        String otp = otps
            .findTopByEmailIgnoreCaseAndOtpTypeAndUsedFalseOrderByCreatedAtDesc(WINNER + "@auctionhub.vn", "ORDER_PAYMENT_" + orderId)
            .orElseThrow()
            .getOtpCode();
        mvc.perform(
            as(WINNER, post("/api/orders/{id}/payments", orderId)).content(
                "{\"paymentMethod\":\"" + method + "\",\"otpCode\":\"" + otp + "\"}"
            )
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("PAID"));
    }

    private void assertBidHold(int expected) throws Exception {
        mvc.perform(as(WINNER, get("/api/me/wallet")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.bidHoldBalance").value(expected));
    }
}
