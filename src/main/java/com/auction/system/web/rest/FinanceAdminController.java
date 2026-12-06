package com.auction.system.web.rest;

import com.auction.system.service.FinanceAdminService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/finance")
@PreAuthorize("hasAnyAuthority('ROLE_FINANCE_ADMIN', 'ROLE_SYSTEM_ADMIN', 'ROLE_SUPER_ADMIN')")
public class FinanceAdminController {

    private final FinanceAdminService financeAdminService;

    public FinanceAdminController(FinanceAdminService financeAdminService) {
        this.financeAdminService = financeAdminService;
    }

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getFinanceOverview(
        @RequestParam(value = "fromDate", required = false) String fromDate,
        @RequestParam(value = "toDate", required = false) String toDate
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getFinanceOverview(fromDate, toDate)));
    }

    @GetMapping("/topups")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getTopupTransactions(
        @RequestParam(value = "userId", required = false) Long userId,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getTopupTransactions(userId, status, q, page, size)));
    }

    @GetMapping("/withdrawals")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getWithdrawalRequests(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getWithdrawalRequests(status, q, page, size)));
    }

    @GetMapping("/withdrawals/{withdrawalId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getWithdrawalDetail(@PathVariable("withdrawalId") Long withdrawalId) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getWithdrawalDetail(withdrawalId)));
    }

    @PatchMapping("/withdrawals/{withdrawalId:\\d+}/process")
    public ResponseEntity<ApiResponse<Map<String, Object>>> processWithdrawalRequest(
        @PathVariable("withdrawalId") Long withdrawalId,
        @RequestBody Map<String, String> body
    ) {
        return ResponseEntity.ok(
            ApiResponse.success(
                financeAdminService.processWithdrawalRequest(withdrawalId, body.get("action"), body.get("rejectReason"))
            )
        );
    }

    @GetMapping("/deposits")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getDeposits(
        @RequestParam(value = "auctionId", required = false) Long auctionId,
        @RequestParam(value = "userId", required = false) Long userId,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getDeposits(auctionId, userId, status, q, page, size)));
    }

    @GetMapping("/deposits/{depositId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getDepositDetail(@PathVariable("depositId") Long depositId) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getDepositDetail(depositId)));
    }

    @GetMapping("/auction-payments")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAuctionPayments(
        @RequestParam(value = "auctionId", required = false) Long auctionId,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getAuctionPayments(auctionId, status, q, page, size)));
    }

    @GetMapping("/payments/{paymentId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getPaymentDetailAdmin(@PathVariable("paymentId") Long paymentId) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getPaymentDetailAdmin(paymentId)));
    }

    @GetMapping("/revenue")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getRevenueAndFees(
        @RequestParam(value = "fromDate", required = false) String fromDate,
        @RequestParam(value = "toDate", required = false) String toDate,
        @RequestParam(value = "feeType", required = false) String feeType
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getRevenueAndFees(fromDate, toDate, feeType)));
    }

    @GetMapping("/fee-policy")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getFeePolicy() {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getFeePolicy()));
    }

    @PutMapping("/fee-policy")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateFeePolicy(@RequestBody Map<String, BigDecimal> body) {
        return ResponseEntity.ok(
            ApiResponse.success(financeAdminService.updateFeePolicy(body.get("serviceFeePercent"), body.get("depositPercent")))
        );
    }

    @GetMapping("/transactions")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAllTransactionsAdmin(
        @RequestParam(value = "type", required = false) String type,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "userId", required = false) Long userId,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getAllTransactionsAdmin(type, status, userId, q, page, size)));
    }

    @GetMapping("/abnormal-transactions")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAbnormalTransactions(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getAbnormalTransactions(status, q, page, size)));
    }

    @PatchMapping("/abnormal-transactions/{alertId:\\d+}/process")
    public ResponseEntity<ApiResponse<Map<String, Object>>> processAbnormalTransaction(
        @PathVariable("alertId") Long alertId,
        @RequestBody Map<String, String> body
    ) {
        return ResponseEntity.ok(
            ApiResponse.success(financeAdminService.processAbnormalTransaction(alertId, body.get("resolution"), body.get("note")))
        );
    }

    @PostMapping("/reports/export")
    public ResponseEntity<ApiResponse<Map<String, Object>>> generateFinancialReport(@RequestBody(required = false) Map<String, String> body) {
        Map<String, String> req = body != null ? body : Map.of();
        return ResponseEntity.ok(
            ApiResponse.success(financeAdminService.generateFinancialReport(req.get("reportType"), req.get("fromDate"), req.get("toDate")))
        );
    }

    @GetMapping("/refunds")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getRefundRequestsAdmin(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(financeAdminService.getRefundRequestsAdmin(status, q, page, size)));
    }

    @PatchMapping("/refunds/{refundId:\\d+}/process")
    public ResponseEntity<ApiResponse<Map<String, Object>>> processRefundRequestAdmin(
        @PathVariable("refundId") Long refundId,
        @RequestBody Map<String, String> body
    ) {
        return ResponseEntity.ok(
            ApiResponse.success(financeAdminService.processRefundRequestAdmin(refundId, body.get("action"), body.get("reason")))
        );
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
