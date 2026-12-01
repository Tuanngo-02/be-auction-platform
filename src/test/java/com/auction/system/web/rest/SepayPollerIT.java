package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.User;
import com.auction.system.repository.UserRepository;
import com.auction.system.repository.WalletRepository;
import com.auction.system.repository.WalletTransactionRepository;
import com.auction.system.service.payment.SepayApiClient;
import com.auction.system.service.payment.SepayTransactionPoller;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;

/** Integration tests for {@link SepayTransactionPoller}: kéo giao dịch qua SePay API v2 để cộng tiền nạp. */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
@WithMockUser(username = SepayPollerIT.LOGIN, authorities = "ROLE_BIDDER")
@TestPropertySource(
    properties = {
        "SEPAY_WEBHOOK_API_KEY=test-key",
        "SEPAY_BANK_ACCOUNT=0010000000355",
        "SEPAY_BANK_NAME=Vietcombank",
        "SEPAY_ACCOUNT_NAME=CONG TY AUCTIONHUB",
        "sepay.poll-initial-delay-ms=3600000",
    }
)
class SepayPollerIT {

    static final String LOGIN = "sepay_poller_it_bidder";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private WalletTransactionRepository transactionRepository;

    @Autowired
    private SepayTransactionPoller poller;

    @MockitoBean
    private SepayApiClient apiClient;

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
        when(apiClient.isConfigured()).thenReturn(true);
        when(apiClient.baseUrl()).thenReturn("https://userapi-sandbox.sepay.vn/v2");
    }

    private BigDecimal available() {
        return walletRepository
            .findByUserId(bidder.getId())
            .map(w -> w.getCoinBalance())
            .orElse(BigDecimal.ZERO);
    }

    private String createSepayTopup(long amount) throws Exception {
        String body = mockMvc
            .perform(
                post("/api/me/wallet/topups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\":" + amount + ",\"gateway\":\"SEPAY\"}")
            )
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
        return mapper.readTree(body).at("/data/transaction/referenceCode").asText();
    }

    private static SepayApiClient.Transaction tx(String id, String code, String content, long amount) {
        return new SepayApiClient.Transaction(
            id,
            "2026-12-02 09:00:00",
            "0010000000355",
            "in",
            BigDecimal.valueOf(amount),
            content,
            "FT26336",
            code,
            "Vietcombank"
        );
    }

    @Test
    void pollerCreditsMatchingPendingTopupOnlyOnce() throws Exception {
        String ref = createSepayTopup(250_000);
        when(apiClient.listIncomingTransactions(eq("NAP"), any(), eq(1))).thenReturn(
            new SepayApiClient.TransactionPage(
                List.of(
                    tx("uuid-other", "NAPZZZZZZZZ", "NAPZZZZZZZZ", 99_000),
                    tx("uuid-1", null, "MBVCB " + ref.toLowerCase() + " nap tien", 250_000)
                ),
                false
            )
        );

        assertThat(poller.poll()).isEqualTo(1);
        assertThat(available()).isEqualByComparingTo("250000");
        assertThat(transactionRepository.findByReferenceCode(ref).orElseThrow().getDescription()).contains("SePay #API-uuid-1");

        // Lượt sau: không còn lệnh chờ nên không gọi SePay và không cộng thêm.
        assertThat(poller.poll()).isZero();
        assertThat(available()).isEqualByComparingTo("250000");
        verify(apiClient, times(1)).listIncomingTransactions(any(), any(), anyInt());
    }

    @Test
    void pollerSkipsWhenNothingPendingOrApiFails() throws Exception {
        assertThat(poller.poll()).isZero();
        verify(apiClient, never()).listIncomingTransactions(any(), any(), anyInt());

        createSepayTopup(100_000);
        when(apiClient.listIncomingTransactions(any(), any(), anyInt())).thenThrow(new ResourceAccessException("timeout"));
        assertThat(poller.poll()).isZero();
        assertThat(available()).isEqualByComparingTo("0");
    }
}
