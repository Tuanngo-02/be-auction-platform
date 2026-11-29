package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.UserRefundService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.MyRefundItemDTO;
import com.auction.system.service.dto.PageResponseDTO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/refunds")
@PreAuthorize("isAuthenticated()")
public class UserRefundController {

    private final UserRefundService userRefundService;

    public UserRefundController(UserRefundService userRefundService) {
        this.userRefundService = userRefundService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponseDTO<MyRefundItemDTO>>> listMyRefunds(
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(userRefundService.listMyRefunds(page, size)));
    }

    @GetMapping("/{refundId:\\d+}")
    public ResponseEntity<ApiResponse<MyRefundItemDTO>> getMyRefund(@PathVariable("refundId") Long refundId) {
        return ResponseEntity.ok(ApiResponse.success(userRefundService.getMyRefund(refundId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
