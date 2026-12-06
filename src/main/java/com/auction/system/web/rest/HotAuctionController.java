package com.auction.system.web.rest;

import com.auction.system.service.PopularityService;
import com.auction.system.service.dto.ApiResponse;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Phiên hot" công khai (không cần đăng nhập; GET /api/auctions/* đã permitAll trong SecurityConfiguration).
 * Tách controller riêng để không sửa {@code PublicAuctionController} có sẵn.
 */
@RestController
@RequestMapping("/api/auctions")
public class HotAuctionController {

    private final PopularityService popularityService;

    public HotAuctionController(PopularityService popularityService) {
        this.popularityService = popularityService;
    }

    /** GET /api/auctions/hot?categoryId={id}&limit=10: thẻ phiên (giống GET /api/auctions) kèm rank và hotScore. */
    @GetMapping("/hot")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getHotAuctions(
        @RequestParam(value = "categoryId", required = false) Long categoryId,
        @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return ResponseEntity.ok(ApiResponse.success(popularityService.getHotAuctions(categoryId, limit)));
    }
}
