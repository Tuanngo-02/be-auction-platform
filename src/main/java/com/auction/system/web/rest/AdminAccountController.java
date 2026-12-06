package com.auction.system.web.rest;

import com.auction.system.service.AdminAccountService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** REST API quản lý tài khoản của Super Admin: tạo tài khoản cho các role, cấp liên kết kích hoạt, khóa/mở khóa. */
@RestController
@RequestMapping("/api/admin/accounts")
@PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
public class AdminAccountController {

    private final AdminAccountService service;

    public AdminAccountController(AdminAccountService service) {
        this.service = service;
    }

    public record StatusRequest(String status) {}

    public record ActivationRequest(Boolean sendEmail) {}

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> list(
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) String role,
        @RequestParam(required = false) String status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.listAccounts(keyword, role, status, page, size)));
    }

    @GetMapping("/meta")
    public ResponseEntity<ApiResponse<Map<String, Object>>> meta() {
        return ResponseEntity.ok(ApiResponse.success(service.getRoleSummary()));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(@RequestBody AdminAccountService.CreateAccountRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(service.createAccount(req)));
    }

    @PostMapping("/{userId:\\d+}/activation-link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> resendActivation(
        @PathVariable Long userId,
        @RequestBody(required = false) ActivationRequest req
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.resendActivation(userId, req == null ? null : req.sendEmail())));
    }

    @PatchMapping("/{userId:\\d+}/status")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateStatus(@PathVariable Long userId, @RequestBody StatusRequest req) {
        return ResponseEntity.ok(ApiResponse.success(service.updateStatus(userId, req == null ? null : req.status())));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
