package com.auction.system.web.rest;

import com.auction.system.service.PopularityAdminService;
import com.auction.system.service.PopularityAdminService.UpdateConfigRequest;
import com.auction.system.service.dto.ApiResponse;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Quản trị tham số "Phiên hot": xem / sửa trọng số và tính lại danh sách ngay.
 * Đặt dưới /api/admin/auction/** để SecurityConfiguration có sẵn cho phép cả Auction Admin truy cập.
 */
@RestController
@RequestMapping("/api/admin/auction/popularity")
@PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN', 'ROLE_SYSTEM_ADMIN', 'ROLE_AUCTION_ADMIN')")
public class AdminPopularityController {

    private final PopularityAdminService popularityAdminService;

    public AdminPopularityController(PopularityAdminService popularityAdminService) {
        this.popularityAdminService = popularityAdminService;
    }

    @GetMapping("/config")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getConfig() {
        return ResponseEntity.ok(ApiResponse.success(popularityAdminService.getConfig()));
    }

    @PutMapping("/config")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateConfig(@RequestBody UpdateConfigRequest request) {
        return ResponseEntity.ok(ApiResponse.success(popularityAdminService.updateConfig(request)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<Map<String, Object>>> refresh() {
        return ResponseEntity.ok(ApiResponse.success(popularityAdminService.refresh()));
    }
}
