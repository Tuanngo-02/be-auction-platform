package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SupportAdminService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** REST API cho Support Admin (tiếp nhận & xử lý khiếu nại). */
@RestController
@RequestMapping("/api/admin/support")
@PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN', 'ROLE_SYSTEM_ADMIN', 'ROLE_SUPPORT_ADMIN')")
public class SupportAdminController {

    private final SupportAdminService service;

    public SupportAdminController(SupportAdminService service) {
        this.service = service;
    }

    public record AssignRequest(Long supportAdminId) {}

    public record ProcessRequest(String status, String resolutionNote) {}

    public record MessageRequest(List<Long> recipientIds, String content) {}

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> overview() {
        return ResponseEntity.ok(ApiResponse.success(service.getOverview()));
    }

    @GetMapping("/complaints")
    public ResponseEntity<ApiResponse<PageResponseDTO<Map<String, Object>>>> list(
        @RequestParam(required = false) String status,
        @RequestParam(required = false) Boolean assignedToMe,
        @RequestParam(required = false) String keyword,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.listComplaints(status, assignedToMe, keyword, page, size)));
    }

    @GetMapping("/complaints/{complaintId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> detail(@PathVariable Long complaintId) {
        return ResponseEntity.ok(ApiResponse.success(service.getComplaintDetail(complaintId)));
    }

    @PatchMapping("/complaints/{complaintId:\\d+}/assign")
    public ResponseEntity<ApiResponse<Map<String, Object>>> assign(
        @PathVariable Long complaintId,
        @RequestBody(required = false) AssignRequest req
    ) {
        return ResponseEntity.ok(ApiResponse.success(service.assign(complaintId, req == null ? null : req.supportAdminId())));
    }

    @PatchMapping("/complaints/{complaintId:\\d+}/process")
    public ResponseEntity<ApiResponse<Map<String, Object>>> process(@PathVariable Long complaintId, @RequestBody ProcessRequest req) {
        return ResponseEntity.ok(ApiResponse.success(service.process(complaintId, req.status(), req.resolutionNote())));
    }

    @PostMapping("/complaints/{complaintId:\\d+}/evidence-requests")
    public ResponseEntity<ApiResponse<Map<String, Object>>> evidenceRequest(
        @PathVariable Long complaintId,
        @RequestBody MessageRequest req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.created(service.createEvidenceRequest(complaintId, req.recipientIds(), req.content()))
        );
    }

    @PostMapping("/complaints/{complaintId:\\d+}/responses")
    public ResponseEntity<ApiResponse<Map<String, Object>>> response(@PathVariable Long complaintId, @RequestBody MessageRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.created(service.sendResponse(complaintId, req.recipientIds(), req.content()))
        );
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
