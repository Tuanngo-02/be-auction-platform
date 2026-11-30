package com.auction.system.web.rest;

import com.auction.system.service.AuctionDepositService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Đăng ký + đặt cọc phiên đấu giá và các khoản cọc của tôi (UC-AUT-BID-03/04/13, WAL-07). */
@RestController
@RequestMapping("/api")
@PreAuthorize("isAuthenticated()")
public class AuctionDepositController {

    private final AuctionDepositService depositService;

    public AuctionDepositController(AuctionDepositService depositService) {
        this.depositService = depositService;
    }

    /** Trạng thái cọc của tôi trong phiên: số tiền cần cọc, đã cọc chưa, có thể cọc/hủy không. */
    @GetMapping("/auctions/{auctionId:\\d+}/deposit")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyAuctionDeposit(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(depositService.getMyAuctionDeposit(auctionId)));
    }

    /** Đăng ký tham gia và khóa tiền cọc từ ví. */
    @PostMapping("/auctions/{auctionId:\\d+}/deposit")
    public ResponseEntity<ApiResponse<Map<String, Object>>> placeDeposit(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(depositService.placeDeposit(auctionId)));
    }

    /** Hủy đăng ký trước khi phiên bắt đầu (chưa đặt giá) và hoàn cọc về ví. */
    @PostMapping("/auctions/{auctionId:\\d+}/cancel-registration")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancelRegistration(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(depositService.cancelRegistration(auctionId)));
    }

    /** WAL-07: thống kê cọc theo trạng thái. */
    @GetMapping("/me/deposits/summary")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyDepositSummary() {
        return ResponseEntity.ok(ApiResponse.success(depositService.getMyDepositSummary()));
    }

    /** WAL-07: danh sách cọc theo phiên, lọc theo trạng thái LOCKED/RELEASED/DEDUCTED. */
    @GetMapping("/me/deposits")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> listMyDeposits(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(depositService.listMyDeposits(status, page, size)));
    }

    /** WAL-07: chi tiết một khoản cọc kèm lịch sử xử lý. */
    @GetMapping("/me/deposits/{depositId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyDeposit(@PathVariable("depositId") Long depositId) {
        return ResponseEntity.ok(ApiResponse.success(depositService.getMyDeposit(depositId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
