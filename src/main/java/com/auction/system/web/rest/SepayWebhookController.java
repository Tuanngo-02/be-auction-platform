package com.auction.system.web.rest;

import com.auction.system.service.WalletService;
import com.auction.system.service.dto.SepayWebhookDTO;
import com.auction.system.service.payment.SepayPaymentGateway;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Webhook SePay báo giao dịch chuyển khoản (permitAll trong SecurityConfiguration, xác thực bằng API Key).
 * <p>
 * SePay coi là thành công khi nhận HTTP 200 với body đúng {@code {"success": true}} trong 30 giây; ngược lại sẽ gửi lại
 * (tối đa 7 lần). Xử lý idempotent: chỉ giao dịch nạp đang PENDING mới được cộng tiền.
 */
@RestController
@RequestMapping("/api/payment-gateway/sepay")
public class SepayWebhookController {

    private static final Logger LOG = LoggerFactory.getLogger(SepayWebhookController.class);

    private final WalletService walletService;
    private final SepayPaymentGateway sepayGateway;

    public SepayWebhookController(WalletService walletService, SepayPaymentGateway sepayGateway) {
        this.walletService = walletService;
        this.sepayGateway = sepayGateway;
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> webhook(
        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
        @RequestBody SepayWebhookDTO payload
    ) {
        if (!sepayGateway.isValidWebhookAuthorization(authorization)) {
            LOG.warn("Rejected SePay webhook with invalid API key (id={})", payload != null ? payload.id() : null);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("success", false, "message", "Unauthorized"));
        }
        walletService.handleSepayWebhook(payload);
        return ResponseEntity.ok(Map.of("success", true));
    }
}
