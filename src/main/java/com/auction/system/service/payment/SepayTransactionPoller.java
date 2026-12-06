package com.auction.system.service.payment;

import com.auction.system.domain.WalletTransaction;
import com.auction.system.service.WalletService;
import com.auction.system.service.dto.SepayWebhookDTO;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Luồng kéo (pull) của SePay: định kỳ hỏi SePay API v2 các giao dịch tiền vào có mã {@code NAP...} và cộng tiền cho lệnh
 * nạp SePay đang chờ, bằng đúng {@link WalletService#handleSepayWebhook} của luồng webhook (nên không cộng trùng dù cả
 * webhook lẫn poller cùng thấy một giao dịch).
 * <p>
 * Chỉ chạy khi có {@code SEPAY_API_TOKEN} và đang có lệnh nạp SePay PENDING trong 24 giờ gần nhất, nên không tốn
 * request khi không cần. Chu kỳ {@code sepay.poll-interval-ms} (mặc định 10 giây), tối đa 3 trang/lần để không vượt
 * giới hạn 3 request/giây của SePay.
 */
@Component
public class SepayTransactionPoller {

    private static final Logger LOG = LoggerFactory.getLogger(SepayTransactionPoller.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_PAGES = 3;

    private final SepayApiClient apiClient;
    private final WalletService walletService;

    public SepayTransactionPoller(SepayApiClient apiClient, WalletService walletService) {
        this.apiClient = apiClient;
        this.walletService = walletService;
    }

    @Scheduled(fixedDelayString = "${sepay.poll-interval-ms:10000}", initialDelayString = "${sepay.poll-initial-delay-ms:20000}")
    public void scheduledPoll() {
        poll();
    }

    /** Một lượt đối soát. Trả về số lệnh nạp được cộng tiền. */
    public int poll() {
        if (!apiClient.isConfigured()) {
            return 0;
        }
        List<WalletTransaction> pending = walletService.findPendingSepayTopups(Instant.now().minus(24, ChronoUnit.HOURS));
        if (pending.isEmpty()) {
            return 0;
        }
        Set<String> codes = pending.stream().map(WalletTransaction::getReferenceCode).collect(Collectors.toSet());
        LocalDate fromDate = pending
            .stream()
            .map(WalletTransaction::getCreatedAt)
            .min(Comparator.naturalOrder())
            .orElse(Instant.now())
            .atZone(ZONE)
            .toLocalDate();

        int credited = 0;
        try {
            for (int page = 1; page <= MAX_PAGES && !codes.isEmpty(); page++) {
                SepayApiClient.TransactionPage result = apiClient.listIncomingTransactions(WalletService.TOPUP_CODE_PREFIX, fromDate, page);
                for (SepayApiClient.Transaction t : result.items()) {
                    SepayWebhookDTO payload = toPayload(t);
                    String code = WalletService.resolveTopupCode(payload);
                    if (code == null || !codes.contains(code)) {
                        continue;
                    }
                    if (walletService.handleSepayWebhook(payload)) {
                        credited++;
                        codes.remove(code);
                        LOG.info("SePay API v2: credited top-up {} from transaction {}", code, t.id());
                    }
                }
                if (!result.hasMore()) {
                    break;
                }
            }
        } catch (RestClientException e) {
            LOG.warn("SePay API v2 polling failed ({}): {}", apiClient.baseUrl(), e.getMessage());
        }
        return credited;
    }

    private static SepayWebhookDTO toPayload(SepayApiClient.Transaction t) {
        return new SepayWebhookDTO(
            "API-" + t.id(),
            t.bankBrandName(),
            t.transactionDate(),
            t.accountNumber(),
            t.code(),
            t.transactionContent(),
            t.transferType(),
            t.amountIn(),
            t.referenceNumber(),
            "SePay API v2"
        );
    }
}
