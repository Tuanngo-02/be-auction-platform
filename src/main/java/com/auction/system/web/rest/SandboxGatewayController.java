package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.WalletService;
import com.auction.system.service.dto.ApiResponse;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Callback của cổng thanh toán giả lập (Sandbox). Trang thanh toán Sandbox phía FE gọi endpoint này với kết quả
 * SUCCESS / FAILED / CANCELLED. Khi tích hợp cổng thật (VNPay/MoMo…), cổng đó sẽ có IPN riêng.
 */
@RestController
@RequestMapping("/api/payment-gateway/sandbox")
@PreAuthorize("isAuthenticated()")
public class SandboxGatewayController {

    private final WalletService walletService;

    public SandboxGatewayController(WalletService walletService) {
        this.walletService = walletService;
    }

    public record SandboxResultRequest(String result) {}

    @PostMapping("/{referenceCode}/complete")
    public ResponseEntity<ApiResponse<Map<String, Object>>> complete(
        @PathVariable("referenceCode") String referenceCode,
        @RequestBody SandboxResultRequest request
    ) {
        return ResponseEntity.ok(
            ApiResponse.success(walletService.completeSandboxTopup(referenceCode, request == null ? null : request.result()))
        );
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
