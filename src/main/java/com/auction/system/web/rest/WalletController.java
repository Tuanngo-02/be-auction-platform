package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.WalletService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Ví của người dùng đang đăng nhập (Bidder và Seller): WAL-01..06. */
@RestController
@RequestMapping("/api/me/wallet")
@PreAuthorize("isAuthenticated()")
public class WalletController {

    private final WalletService walletService;

    public WalletController(WalletService walletService) {
        this.walletService = walletService;
    }

    public record TopupRequest(BigDecimal amount, String gateway) {}

    public record WithdrawalCreateRequest(BigDecimal amount, String bankName, String bankAccountNumber, String bankAccountHolder) {}

    /** WAL-01: số dư khả dụng, đang khóa cọc, chờ rút, giao dịch gần đây, cọc đang khóa. */
    @GetMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> getOverview() {
        return ResponseEntity.ok(ApiResponse.success(walletService.getOverview()));
    }

    /** WAL-02: tạo giao dịch nạp tiền PENDING và trả URL cổng thanh toán (chỉ Bidder). */
    @PostMapping("/topups")
    @PreAuthorize("hasAuthority('ROLE_BIDDER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createTopup(@RequestBody TopupRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.created(
                walletService.createTopup(request == null ? null : request.amount(), request == null ? null : request.gateway())
            )
        );
    }

    /** WAL-03: kết quả nạp tiền theo mã tham chiếu (chỉ Bidder). */
    @GetMapping("/topups/{referenceCode}")
    @PreAuthorize("hasAuthority('ROLE_BIDDER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getTopup(@PathVariable("referenceCode") String referenceCode) {
        return ResponseEntity.ok(ApiResponse.success(walletService.getTopup(referenceCode)));
    }

    /** WAL-04: gửi yêu cầu rút tiền, giữ tiền chờ Tài chính xử lý. */
    @PostMapping("/withdrawals")
    public ResponseEntity<ApiResponse<Map<String, Object>>> requestWithdrawal(@RequestBody WithdrawalCreateRequest request) {
        if (request == null) {
            request = new WithdrawalCreateRequest(null, null, null, null);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.created(
                walletService.requestWithdrawal(
                    request.amount(),
                    request.bankName(),
                    request.bankAccountNumber(),
                    request.bankAccountHolder()
                )
            )
        );
    }

    @GetMapping("/withdrawals")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> listWithdrawals(
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(walletService.listWithdrawals(page, size)));
    }

    /** WAL-06: chi tiết yêu cầu rút (số tài khoản đã được che). */
    @GetMapping("/withdrawals/{withdrawalId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getWithdrawal(@PathVariable("withdrawalId") Long withdrawalId) {
        return ResponseEntity.ok(ApiResponse.success(walletService.getWithdrawal(withdrawalId)));
    }

    @PostMapping("/withdrawals/{withdrawalId:\\d+}/cancel")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancelWithdrawal(@PathVariable("withdrawalId") Long withdrawalId) {
        return ResponseEntity.ok(ApiResponse.success(walletService.cancelWithdrawal(withdrawalId)));
    }

    /** Tài khoản ngân hàng của lần rút gần nhất để điền sẵn form rút. */
    @GetMapping("/bank-account")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getLastBankAccount() {
        return ResponseEntity.ok(ApiResponse.success(walletService.getLastBankAccount()));
    }

    /** WAL-05: lịch sử giao dịch, lọc theo nhóm loại (TOPUP/WITHDRAWAL/DEPOSIT/PAYMENT/REFUND), trạng thái, khoảng ngày. */
    @GetMapping("/transactions")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> listTransactions(
        @RequestParam(value = "type", required = false) String type,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(walletService.listTransactions(type, status, from, to, page, size)));
    }

    /** WAL-06: chi tiết giao dịch. */
    @GetMapping("/transactions/{transactionId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getTransaction(@PathVariable("transactionId") Long transactionId) {
        return ResponseEntity.ok(ApiResponse.success(walletService.getTransaction(transactionId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
