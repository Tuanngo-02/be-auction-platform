package com.auction.system.service.payment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Client SePay API v2 (https://developer.sepay.vn/vi/sepay-api/v2/gioi-thieu), dùng để backend chủ động kéo giao dịch
 * tiền vào khi webhook không tới được (chạy localhost) hoặc để đối soát.
 * <p>
 * Cấu hình: {@code SEPAY_API_TOKEN} (Bearer token tạo ở my.sepay.vn → Cấu hình công ty → API Access; token Test mode
 * chỉ dùng được với host sandbox) và {@code SEPAY_API_BASE_URL} (mặc định sandbox
 * {@code https://userapi-sandbox.sepay.vn/v2}; production là {@code https://userapi.sepay.vn/v2}).
 * Giới hạn của SePay: 3 request/giây/IP.
 */
@Component
public class SepayApiClient {

    public static final String SANDBOX_BASE_URL = "https://userapi-sandbox.sepay.vn/v2";

    private final String token;
    private final String baseUrl;
    private final RestClient restClient;

    public SepayApiClient(
        @Value("${SEPAY_API_TOKEN:}") String token,
        @Value("${SEPAY_API_BASE_URL:" + SANDBOX_BASE_URL + "}") String baseUrl
    ) {
        this.token = StringUtils.trimToEmpty(token);
        this.baseUrl = StringUtils.removeEnd(StringUtils.defaultIfBlank(baseUrl, SANDBOX_BASE_URL).trim(), "/");
        // java.net.http client: không ghi header (Bearer token) ra log như HttpURLConnection ở mức DEBUG.
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
        );
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = RestClient.builder().baseUrl(this.baseUrl).requestFactory(requestFactory).build();
    }

    public boolean isConfigured() {
        return !token.isEmpty();
    }

    public String baseUrl() {
        return baseUrl;
    }

    /**
     * {@code GET /transactions?transfer_type=in&q=...&transaction_date_from=...}, mới nhất trước.
     *
     * @param query  chuỗi tìm trong mã tham chiếu, nội dung và {@code code} (ví dụ tiền tố {@code NAP})
     * @param fromDate ngày bắt đầu (bao gồm), theo giờ Việt Nam
     * @param page   trang, bắt đầu từ 1
     */
    public TransactionPage listIncomingTransactions(String query, LocalDate fromDate, int page) {
        TransactionsResponse response = restClient
            .get()
            .uri(uri ->
                uri
                    .path("/transactions")
                    .queryParam("transfer_type", "in")
                    .queryParam("q", query)
                    .queryParam("transaction_date_from", fromDate.toString())
                    .queryParam("transaction_date_sort", "desc")
                    .queryParam("per_page", 100)
                    .queryParam("page", page)
                    .build()
            )
            .header("Authorization", "Bearer " + token)
            .retrieve()
            .body(TransactionsResponse.class);
        if (response == null || response.data() == null) {
            return new TransactionPage(List.of(), false);
        }
        boolean hasMore =
            response.meta() != null && response.meta().pagination() != null && Boolean.TRUE.equals(response.meta().pagination().hasMore());
        return new TransactionPage(response.data(), hasMore);
    }

    public record TransactionPage(List<Transaction> items, boolean hasMore) {}

    /** Một giao dịch trong {@code GET /v2/transactions}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transaction(
        String id,
        @JsonProperty("transaction_date") String transactionDate,
        @JsonProperty("account_number") String accountNumber,
        @JsonProperty("transfer_type") String transferType,
        @JsonProperty("amount_in") BigDecimal amountIn,
        @JsonProperty("transaction_content") String transactionContent,
        @JsonProperty("reference_number") String referenceNumber,
        String code,
        @JsonProperty("bank_brand_name") String bankBrandName
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TransactionsResponse(String status, List<Transaction> data, Meta meta) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Meta(Pagination pagination) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Pagination(@JsonProperty("has_more") Boolean hasMore) {}
}
