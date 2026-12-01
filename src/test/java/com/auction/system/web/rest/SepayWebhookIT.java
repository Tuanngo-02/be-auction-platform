package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.User;
import com.auction.system.domain.WalletTransaction;
import com.auction.system.repository.UserRepository;
import com.auction.system.repository.WalletRepository;
import com.auction.system.repository.WalletTransactionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Integration tests for {@link SepayWebhookController}: nạp tiền chuyển khoản qua webhook SePay. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
@WithMockUser(username = SepayWebhookIT.LOGIN, authorities = "ROLE_BIDDER")
@TestPropertySource(
    properties = {
        "SEPAY_WEBHOOK_API_KEY=" + SepayWebhookIT.API_KEY,
        "SEPAY_BANK_ACCOUNT=0010000000355",
        "SEPAY_BANK_NAME=Vietcombank",
        "SEPAY_ACCOUNT_NAME=CONG TY AUCTIONHUB",
        "sepay.simulator-enabled=true",
    }
)
class SepayWebhookIT {

    static final String LOGIN = "sepay_it_bidder";
    static final String API_KEY = "test-sepay-key-123";
    private static final String WEBHOOK = "/api/payment-gateway/sepay/webhook";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository transactionRepository;

    private final ObjectMapper mapper = new ObjectMapper();

    private User bidder;

    @BeforeEach
    void initData() {
        User u = new User();
        u.setLogin(LOGIN);
        u.setEmail(LOGIN + "@example.com");
        u.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        u.setActivated(true);
        u.setFullName(LOGIN);
        u.setLangKey("vi");
        bidder = userRepository.saveAndFlush(u);
    }

    private BigDecimal available() {
        return walletRepository.findByUserId(bidder.getId()).orElseThrow().getCoinBalance();
    }

    private String createSepayTopup(long amount) throws Exception {
        String body = mockMvc
            .perform(
                post("/api/me/wallet/topups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\":" + amount + ",\"gateway\":\"SEPAY\"}")
            )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.transaction.status").value("PENDING"))
            .andExpect(jsonPath("$.data.paymentInfo.accountNumber").value("0010000000355"))
            .andReturn()
            .getResponse()
            .getContentAsString();
        var json = mapper.readTree(body);
        String ref = json.at("/data/transaction/referenceCode").asText();
        assertThat(ref).matches("NAP[A-Z0-9]{8}");
        assertThat(json.at("/data/paymentUrl").asText()).isEqualTo("/app/wallet/sepay/" + ref);
        assertThat(json.at("/data/paymentInfo/qrUrl").asText())
            .contains("qr.sepay.vn/img")
            .contains("des=" + ref);
        return ref;
    }

    private static String payload(long id, String code, String content, String type, long amount) {
        return (
            "{\"id\":" +
            id +
            ",\"gateway\":\"Vietcombank\",\"transactionDate\":\"2026-12-01 10:00:00\",\"accountNumber\":\"0010000000355\"," +
            "\"subAccount\":null,\"code\":" +
            (code == null ? "null" : "\"" + code + "\"") +
            ",\"content\":\"" +
            content +
            "\",\"transferType\":\"" +
            type +
            "\",\"description\":\"\",\"transferAmount\":" +
            amount +
            ",\"accumulated\":0,\"referenceCode\":\"FT26335\"}"
        );
    }

    @Test
    void gatewayIsListedInWalletOverview() throws Exception {
        mockMvc
            .perform(get("/api/me/wallet"))
            .andExpect(jsonPath("$.data.gateways[?(@.code == 'SEPAY')].enabled").value(org.hamcrest.Matchers.contains(true)));
    }

    @Test
    void webhookCreditsTopupOnceAndRepliesSuccessTrue() throws Exception {
        String ref = createSepayTopup(500_000);
        String body = payload(92704, ref, ref + " chuyen tien", "in", 500_000);

        mockMvc
            .perform(
                post(WEBHOOK)
                    .header("Authorization", "Apikey " + API_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body)
            )
            .andExpect(status().isOk())
            .andExpect(content().json("{\"success\":true}", true));
        assertThat(available()).isEqualByComparingTo("500000");

        // SePay gửi lại cùng giao dịch: vẫn trả success nhưng không cộng trùng.
        mockMvc
            .perform(
                post(WEBHOOK)
                    .header("Authorization", "Apikey " + API_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body)
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));
        assertThat(available()).isEqualByComparingTo("500000");

        mockMvc
            .perform(get("/api/me/wallet/topups/" + ref))
            .andExpect(jsonPath("$.data.transaction.status").value("SUCCESS"))
            .andExpect(jsonPath("$.data.paymentInfo").doesNotExist());
    }

    @Test
    void webhookRejectsWrongApiKey() throws Exception {
        String ref = createSepayTopup(100_000);
        mockMvc
            .perform(
                post(WEBHOOK)
                    .header("Authorization", "Apikey wrong")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload(1, ref, ref, "in", 100_000))
            )
            .andExpect(status().isUnauthorized());
        mockMvc
            .perform(
                post(WEBHOOK)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload(1, ref, ref, "in", 100_000))
            )
            .andExpect(status().isUnauthorized());
        assertThat(available()).isEqualByComparingTo("0");
    }

    @Test
    void webhookFallsBackToContentAndCreditsActualAmount() throws Exception {
        String ref = createSepayTopup(200_000);
        // SePay không tách được code; nội dung viết thường, số tiền chuyển khác số yêu cầu.
        mockMvc
            .perform(
                post(WEBHOOK)
                    .header("Authorization", "Apikey " + API_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload(5, null, "MBVCB.123 " + ref.toLowerCase() + " nap vi", "in", 150_000))
            )
            .andExpect(jsonPath("$.success").value(true));
        assertThat(available()).isEqualByComparingTo("150000");
        WalletTransaction tx = transactionRepository.findByReferenceCode(ref).orElseThrow();
        assertThat(tx.getAmount()).isEqualByComparingTo("150000");
        assertThat(tx.getDescription()).contains("SePay #5").contains("thực nhận");
    }

    @Test
    void outgoingAndUnknownCodesAreIgnoredButAcknowledged() throws Exception {
        String ref = createSepayTopup(100_000);
        mockMvc
            .perform(
                post(WEBHOOK)
                    .header("Authorization", "Apikey " + API_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload(7, ref, ref, "out", 100_000))
            )
            .andExpect(jsonPath("$.success").value(true));
        mockMvc
            .perform(
                post(WEBHOOK)
                    .header("Authorization", "Apikey " + API_KEY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload(8, "NAPZZZZZZZZ", "NAPZZZZZZZZ", "in", 100_000))
            )
            .andExpect(jsonPath("$.success").value(true));
        assertThat(available()).isEqualByComparingTo("0");
        assertThat(transactionRepository.findByReferenceCode(ref).orElseThrow().getStatus()).isEqualTo("PENDING");
    }

    @Test
    void simulatorCreditsOwnPendingTopupOnce() throws Exception {
        String ref = createSepayTopup(300_000);
        mockMvc.perform(get("/api/me/wallet/topups/" + ref)).andExpect(jsonPath("$.data.paymentInfo.simulatorEnabled").value(true));
        mockMvc
            .perform(post("/api/payment-gateway/sepay/simulate/" + ref))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.transaction.status").value("SUCCESS"));
        assertThat(available()).isEqualByComparingTo("300000");
        mockMvc.perform(post("/api/payment-gateway/sepay/simulate/" + ref)).andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/payment-gateway/sepay/simulate/NAPNOTEXIST")).andExpect(status().isNotFound());
        assertThat(available()).isEqualByComparingTo("300000");
    }
}
