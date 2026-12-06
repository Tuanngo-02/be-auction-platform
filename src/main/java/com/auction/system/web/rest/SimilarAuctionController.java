package com.auction.system.web.rest;

import com.auction.system.service.AlsoInterestedService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SimilarAuctionService;
import com.auction.system.service.dto.ApiResponse;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Phiên tương tự" và "Người xem phiên này cũng quan tâm" công khai (không cần đăng nhập).
 * Tách controller riêng để không sửa {@code PublicAuctionController} có sẵn.
 */
@RestController
@RequestMapping("/api/auctions")
public class SimilarAuctionController {

    private final SimilarAuctionService similarAuctionService;
    private final AlsoInterestedService alsoInterestedService;

    public SimilarAuctionController(SimilarAuctionService similarAuctionService, AlsoInterestedService alsoInterestedService) {
        this.similarAuctionService = similarAuctionService;
        this.alsoInterestedService = alsoInterestedService;
    }

    /** GET /api/auctions/{auctionId}/similar?limit=10: thẻ phiên (giống GET /api/auctions) kèm score và similarityMode. */
    @GetMapping("/{auctionId:\\d+}/similar")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getSimilarAuctions(
        @PathVariable Long auctionId,
        @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return ResponseEntity.ok(ApiResponse.success(similarAuctionService.getSimilar(auctionId, limit)));
    }

    /**
     * GET /api/auctions/{auctionId}/also-interested?limit=10: "Người xem phiên này cũng quan tâm" (CF item-based).
     * Trả {@code {available, interestedUsers, items}}; {@code available = false} thì FE ẩn mục.
     */
    @GetMapping("/{auctionId:\\d+}/also-interested")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAlsoInterested(
        @PathVariable Long auctionId,
        @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return ResponseEntity.ok(ApiResponse.success(alsoInterestedService.getAlsoInterested(auctionId, limit)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
