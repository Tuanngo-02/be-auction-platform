package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.UserComplaintService;
import com.auction.system.service.dto.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class UserComplaintController {

    private final UserComplaintService userComplaintService;

    public UserComplaintController(UserComplaintService userComplaintService) {
        this.userComplaintService = userComplaintService;
    }

    @PostMapping("/complaints")
    @PreAuthorize("hasAnyAuthority('ROLE_BIDDER', 'ROLE_SELLER')")
    public ResponseEntity<ApiResponse<ComplaintCreatedDTO>> createComplaint(@Valid @RequestBody ComplaintCreateRequestDTO req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(userComplaintService.createComplaint(req)));
    }

    @GetMapping("/me/complaints")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<PageResponseDTO<ComplaintListItemDTO>>> listMyComplaints(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(userComplaintService.listMyComplaints(status, page, size)));
    }

    @GetMapping("/complaints/{complaintId:\\d+}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<ComplaintDetailDTO>> getComplaintDetail(@PathVariable("complaintId") Long complaintId) {
        return ResponseEntity.ok(ApiResponse.success(userComplaintService.getComplaintDetail(complaintId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
