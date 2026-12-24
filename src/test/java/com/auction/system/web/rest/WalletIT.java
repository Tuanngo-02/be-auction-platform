package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.AuctionDepositService;
import com.auction.system.service.ProductInfoFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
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

/** Integration tests for the wallet module: {@link WalletController}, {@link SandboxGatewayController}, {@link AuctionDepositController}. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
@WithMockUser(username = WalletIT.LOGIN, authorities = "ROLE_BIDDER")
class WalletIT {

    static final String LOGIN = "wallet_it_bidder";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private DepositRepository depositRepository;

    @Autowired
    private AuctionDepositService auctionDepositService;

    @Autowired
    private EntityManager em;

    private final ObjectMapper mapper = new ObjectMapper();

    private User bidder;
    private Auction auction;

    @BeforeEach
    void initData() {
        bidder = userRepository.saveAndFlush(user(LOGIN));
        User seller = userRepository.saveAndFlush(user("wallet_it_seller"));

        Category category = new Category();
        category.setCategoryName("Danh mục ví IT " + RandomStringUtils.insecure().nextAlphanumeric(6));
        category = categoryRepository.saveAndFlush(category);

        Product product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(category.getId());
        product.setProductInformation(ProductInfoFormat.compose("Máy ảnh Leica M6", "Leica", "1990", "Đức", "Còn đẹp."));
        product.setCondition("LIKE_NEW");
        product.setApprovalStatus("APPROVED");
        product.setCreatedAt(Instant.now());
        product = productRepository.saveAndFlush(product);

        auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(new BigDecimal("20000000"));
        auction.setBidIncrement(new BigDecimal("500000"));
        auction.setStartAt(Instant.now().plus(1, ChronoUnit.DAYS));
        auction.setEndAt(Instant.now().plus(2, ChronoUnit.DAYS));
        auction.setStatus("SCHEDULED");
        auction = auctionRepository.saveAndFlush(auction);
        em.clear();
    }

    private static User user(String login) {
        User u = new User();
        u.setLogin(login);
        u.setEmail(login + "@example.com");
        u.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        u.setActivated(true);
        u.setFullName(login);
        u.setLangKey("vi");
        return u;
    }

    private BigDecimal available() {
        return walletRepository.findByUserId(bidder.getId()).orElseThrow().getCoinBalance();
    }

    private String topupAndComplete(long amount, String result) throws Exception {
        String body = mockMvc
            .perform(
                post("/api/me/wallet/topups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\":" + amount + ",\"gateway\":\"SANDBOX\"}")
            )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.transaction.status").value("PENDING"))
            .andReturn()
            .getResponse()
            .getContentAsString();
        String ref = mapper.readTree(body).at("/data/transaction/referenceCode").asText();
        mockMvc
            .perform(
                post("/api/payment-gateway/sandbox/" + ref + "/complete")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"result\":\"" + result + "\"}")
            )
            .andExpect(status().isOk());
        return ref;
    }

    @Test
    void topupIsCreditedOnlyOnceAfterGatewaySuccess() throws Exception {
        String ref = topupAndComplete(1_000_000, "SUCCESS");
        assertThat(available()).isEqualByComparingTo("1000000");

        // Callback lặp lại không cộng tiền trùng
        mockMvc
            .perform(
                post("/api/payment-gateway/sandbox/" + ref + "/complete")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"result\":\"SUCCESS\"}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.transaction.status").value("SUCCESS"));
        assertThat(available()).isEqualByComparingTo("1000000");

        mockMvc
            .perform(get("/api/me/wallet/topups/" + ref))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.wallet.availableBalance").value(1000000.0));
    }

    @Test
    void failedTopupDoesNotChangeBalanceAndInvalidAmountIsRejected() throws Exception {
        topupAndComplete(200_000, "FAILED");
        assertThat(available()).isEqualByComparingTo("0");
        mockMvc
            .perform(post("/api/me/wallet/topups").contentType(MediaType.APPLICATION_JSON).content("{\"amount\":5000}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void withdrawalHoldsMoneyAndCancelReturnsIt() throws Exception {
        topupAndComplete(500_000, "SUCCESS");
        String body = mockMvc
            .perform(
                post("/api/me/wallet/withdrawals")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"amount\":200000,\"bankName\":\"Vietcombank\",\"bankAccountNumber\":\"0071000123456\",\"bankAccountHolder\":\"nguyen van a\"}"
                    )
            )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.bankAccountMasked").value("****3456"))
            .andExpect(jsonPath("$.data.bankAccountHolder").value("NGUYEN VAN A"))
            .andReturn()
            .getResponse()
            .getContentAsString();
        assertThat(available()).isEqualByComparingTo("300000");
        mockMvc.perform(get("/api/me/wallet")).andExpect(jsonPath("$.data.pendingWithdrawal").value(200000.0));

        long id = mapper.readTree(body).at("/data/withdrawalId").asLong();
        mockMvc
            .perform(post("/api/me/wallet/withdrawals/" + id + "/cancel"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(available()).isEqualByComparingTo("500000");

        mockMvc
            .perform(
                post("/api/me/wallet/withdrawals")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"amount\":900000,\"bankName\":\"Vietcombank\",\"bankAccountNumber\":\"0071000123456\",\"bankAccountHolder\":\"NGUYEN VAN A\"}"
                    )
            )
            .andExpect(status().isBadRequest());
    }

    private void register() throws Exception {
        mockMvc
            .perform(
                post("/api/auctions/" + auction.getId() + "/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"agreedToTerms\":true}")
            )
            .andExpect(status().isOk());
    }

    /** Đăng ký + cọc + hủy dùng API của BiddingController (dev); ví hiển thị qua các API wallet. */
    private void registerAndDeposit(long amount) throws Exception {
        register();
        mockMvc
            .perform(
                post("/api/auctions/" + auction.getId() + "/deposit")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\":" + amount + "}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("LOCKED"));
    }

    @Test
    void depositCannotBeCancelledByBidderOnceLocked() throws Exception {
        topupAndComplete(3_000_000, "SUCCESS");
        mockMvc
            .perform(get("/api/auctions/" + auction.getId() + "/deposit"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.requiredAmount").value(2000000.0))
            .andExpect(jsonPath("$.data.canRegister").value(true))
            .andExpect(jsonPath("$.data.canDeposit").value(true));

        registerAndDeposit(2_000_000);
        mockMvc
            .perform(get("/api/auctions/" + auction.getId() + "/deposit"))
            .andExpect(jsonPath("$.data.registered").value(true))
            .andExpect(jsonPath("$.data.deposited").value(true))
            .andExpect(jsonPath("$.data.canDeposit").value(false))
            .andExpect(jsonPath("$.data.canCancel").value(false));
        assertThat(available()).isEqualByComparingTo("1000000");
        mockMvc.perform(get("/api/me/wallet")).andExpect(jsonPath("$.data.lockedBalance").value(2000000.0));
        mockMvc
            .perform(get("/api/me/deposits").param("status", "LOCKED"))
            .andExpect(jsonPath("$.data.items[0].productName").value("Máy ảnh Leica M6"));

        mockMvc
            .perform(post("/api/auctions/" + auction.getId() + "/cancel-registration"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.depositlocked"));
        mockMvc
            .perform(get("/api/auctions/" + auction.getId() + "/deposit"))
            .andExpect(jsonPath("$.data.registered").value(true))
            .andExpect(jsonPath("$.data.depositStatus").value("LOCKED"));
        assertThat(available()).isEqualByComparingTo("1000000");
        mockMvc.perform(get("/api/me/wallet/transactions").param("type", "DEPOSIT")).andExpect(jsonPath("$.data.totalElements").value(1));

        // Dữ liệu cũ còn khoản cọc REFUNDED (hủy đăng ký trước đây): vẫn được gộp vào nhóm "đã hoàn".
        Deposit legacy = depositRepository
            .findAll()
            .stream()
            .filter(d -> auction.getId().equals(d.getAuctionId()))
            .findFirst()
            .orElseThrow();
        legacy.setStatus("REFUNDED");
        depositRepository.saveAndFlush(legacy);
        mockMvc.perform(get("/api/me/deposits/summary")).andExpect(jsonPath("$.data.RELEASED.count").value(1));
        mockMvc.perform(get("/api/me/deposits").param("status", "RELEASED")).andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void registrationWithoutDepositCanBeCancelled() throws Exception {
        register();
        mockMvc
            .perform(get("/api/auctions/" + auction.getId() + "/deposit"))
            .andExpect(jsonPath("$.data.registered").value(true))
            .andExpect(jsonPath("$.data.canCancel").value(true));
        mockMvc.perform(post("/api/auctions/" + auction.getId() + "/cancel-registration")).andExpect(status().isOk());
        mockMvc.perform(get("/api/auctions/" + auction.getId() + "/deposit")).andExpect(jsonPath("$.data.registered").value(false));
    }

    @Test
    void depositIsReleasedAutomaticallyWhenAuctionIsCancelled() throws Exception {
        topupAndComplete(2_000_000, "SUCCESS");
        registerAndDeposit(2_000_000);
        assertThat(available()).isEqualByComparingTo("0");

        Auction a = auctionRepository.findById(auction.getId()).orElseThrow();
        a.setStatus("CANCELLED");
        auctionRepository.saveAndFlush(a);
        auctionDepositService.releaseDepositsOfClosedAuctions();

        assertThat(available()).isEqualByComparingTo("2000000");
        assertThat(
            depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(auction.getId(), bidder.getId()).orElseThrow().getStatus()
        ).isEqualTo("RELEASED");
    }

    @Test
    void notEnoughBalanceCannotDeposit() throws Exception {
        mockMvc
            .perform(get("/api/auctions/" + auction.getId() + "/deposit"))
            .andExpect(jsonPath("$.data.canDeposit").value(false))
            .andExpect(jsonPath("$.data.reason").value("Số dư khả dụng không đủ để đặt cọc"));
        JsonNode overview = mapper.readTree(mockMvc.perform(get("/api/me/wallet")).andReturn().getResponse().getContentAsString());
        assertThat(overview.at("/data/availableBalance").asDouble()).isZero();
    }
}
