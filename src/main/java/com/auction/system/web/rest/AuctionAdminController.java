package com.auction.system.web.rest;

import com.auction.system.service.AuctionAdminService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * REST API cho Auction Admin. {@code /api/admin/auction/**} đã được giới hạn role trong SecurityConfiguration;
 * {@code @PreAuthorize} nhắc lại để rõ ràng.
 */
@RestController
@RequestMapping("/api/admin/auction")
@PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN', 'ROLE_SYSTEM_ADMIN', 'ROLE_AUCTION_ADMIN')")
public class AuctionAdminController {

    private final AuctionAdminService service;

    public AuctionAdminController(AuctionAdminService service) {
        this.service = service;
    }

    public record DecisionRequest(String decision, String reason) {}

    public record ReasonRequest(String reason) {}

    public record ResumeRequest(String reason, Instant newEndAt) {}

    public record SupplementRequest(String targetType, Long targetId, String content) {}

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> overview() {
        return ResponseEntity.ok(ApiResponse.success(service.getOverview()));
    }

    @GetMapping("/products")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> listProducts(
        @RequestParam(required = false) String approvalStatus,
        @RequestParam(required = false) String aiCheckStatus,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) Long categoryId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.listProducts(approvalStatus, aiCheckStatus, keyword, categoryId, page, size)));
    }

    @GetMapping("/products/{productId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> productDetail(@PathVariable Long productId) {
        return ResponseEntity.ok(ApiResponse.success(service.getProductDetail(productId)));
    }

    @PatchMapping("/products/{productId:\\d+}/moderation")
    public ResponseEntity<ApiResponse<Map<String, Object>>> moderateProduct(
        @PathVariable Long productId,
        @RequestBody DecisionRequest req
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.moderateProduct(productId, req.decision(), req.reason())));
    }

    @GetMapping("/auctions")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> listAuctions(
        @RequestParam(required = false) String status,
        @RequestParam(required = false) Long sellerId,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.listAuctions(status, sellerId, keyword, fromDate, toDate, page, size)));
    }

    @GetMapping("/auctions/{auctionId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> auctionDetail(@PathVariable Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(service.getAuctionDetail(auctionId)));
    }

    @PatchMapping("/auctions/{auctionId:\\d+}/moderation")
    public ResponseEntity<ApiResponse<Map<String, Object>>> moderateAuction(
        @PathVariable Long auctionId,
        @RequestBody DecisionRequest req
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.moderateAuction(auctionId, req.decision(), req.reason())));
    }

    @PatchMapping("/auctions/{auctionId:\\d+}/pause")
    public ResponseEntity<ApiResponse<Map<String, Object>>> pause(@PathVariable Long auctionId, @RequestBody ReasonRequest req) {
        return ResponseEntity.ok(ApiResponse.success(service.pauseAuction(auctionId, req.reason())));
    }

    @PatchMapping("/auctions/{auctionId:\\d+}/cancel")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancel(@PathVariable Long auctionId, @RequestBody ReasonRequest req) {
        return ResponseEntity.ok(ApiResponse.success(service.cancelAuction(auctionId, req.reason())));
    }

    @PatchMapping("/auctions/{auctionId:\\d+}/resume")
    public ResponseEntity<ApiResponse<Map<String, Object>>> resume(@PathVariable Long auctionId, @RequestBody ResumeRequest req) {
        return ResponseEntity.ok(ApiResponse.success(service.resumeAuction(auctionId, req.reason(), req.newEndAt())));
    }

    @GetMapping("/auctions/{auctionId:\\d+}/result")
    public ResponseEntity<ApiResponse<Map<String, Object>>> result(@PathVariable Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(service.getAuctionResult(auctionId)));
    }

    @GetMapping("/fraud-alerts")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> fraudAlerts(
        @RequestParam(required = false) Long auctionId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.listFraudAlerts(auctionId, page, size)));
    }

    @GetMapping("/fraud-alerts/{alertId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> fraudAlert(@PathVariable Long alertId) {
        return ResponseEntity.ok(ApiResponse.success(service.getFraudAlertDetail(alertId)));
    }

    @GetMapping("/reports")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> reports(
        @RequestParam(required = false) Long auctionId,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.listReports(auctionId, page, size)));
    }

    @GetMapping("/reports/{reportId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> report(@PathVariable Long reportId) {
        return ResponseEntity.ok(ApiResponse.success(service.getReportDetail(reportId)));
    }

    @PostMapping("/supplement-requests")
    public ResponseEntity<ApiResponse<Map<String, Object>>> supplement(@RequestBody SupplementRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.created(service.createSupplementRequest(req.targetType(), req.targetId(), req.content()))
        );
    }

    @GetMapping("/moderation-history")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> history(
        @RequestParam(required = false) String targetType,
        @RequestParam(required = false) Long targetId,
        @RequestParam(required = false) Long adminId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(
            ApiResponse.success(service.getModerationHistory(targetType, targetId, adminId, fromDate, toDate, page, size))
        );
    }

    @GetMapping("/statistics")
    public ResponseEntity<ApiResponse<Map<String, Object>>> statistics(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.getStatistics(fromDate, toDate)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
