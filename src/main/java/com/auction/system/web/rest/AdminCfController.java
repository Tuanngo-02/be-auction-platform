package com.auction.system.web.rest;

import com.auction.system.service.CfAdminService;
import com.auction.system.service.CfAdminService.UpdateConfigRequest;
import com.auction.system.service.dto.ApiResponse;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Quản trị tham số "Người xem phiên này cũng quan tâm": xem / sửa và tính lại ngay. */
@RestController
@RequestMapping("/api/admin/cf")
@PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN', 'ROLE_SYSTEM_ADMIN')")
public class AdminCfController {

    private final CfAdminService cfAdminService;

    public AdminCfController(CfAdminService cfAdminService) {
        this.cfAdminService = cfAdminService;
    }

    @GetMapping("/config")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getConfig() {
        return ResponseEntity.ok(ApiResponse.success(cfAdminService.getConfig()));
    }

    @PutMapping("/config")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateConfig(@RequestBody UpdateConfigRequest request) {
        return ResponseEntity.ok(ApiResponse.success(cfAdminService.updateConfig(request)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<Map<String, Object>>> refresh() {
        return ResponseEntity.ok(ApiResponse.success(cfAdminService.refresh()));
    }
}
