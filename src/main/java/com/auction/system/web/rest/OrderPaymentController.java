package com.auction.system.web.rest;

import com.auction.system.service.OrderPaymentService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PayWinningAuctionRequestDTO;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
@PreAuthorize("hasAuthority('ROLE_BIDDER')")
public class OrderPaymentController {

    private final OrderPaymentService orderPaymentService;

    public OrderPaymentController(OrderPaymentService orderPaymentService) {
        this.orderPaymentService = orderPaymentService;
    }

    @GetMapping("/{orderId:\\d+}/payments/summary")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getPaymentSummary(@PathVariable("orderId") Long orderId) {
        return ResponseEntity.ok(ApiResponse.success(orderPaymentService.getPaymentSummary(orderId)));
    }

    @PostMapping("/{orderId:\\d+}/payments/request-otp")
    public ResponseEntity<ApiResponse<Map<String, Object>>> requestPaymentOtp(
        @PathVariable("orderId") Long orderId,
        @RequestBody(required = false) PayWinningAuctionRequestDTO req
    ) {
        return ResponseEntity.ok(ApiResponse.success(orderPaymentService.requestPaymentOtp(orderId, req)));
    }

    @PostMapping("/{orderId:\\d+}/payments")
    public ResponseEntity<ApiResponse<Map<String, Object>>> payWinningAuction(
        @PathVariable("orderId") Long orderId,
        @RequestBody(required = false) PayWinningAuctionRequestDTO req
    ) {
        return ResponseEntity.ok(ApiResponse.success(orderPaymentService.payWinningAuction(orderId, req)));
    }

    @GetMapping("/{orderId:\\d+}/payments/result")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getPaymentResult(@PathVariable("orderId") Long orderId) {
        return ResponseEntity.ok(ApiResponse.success(orderPaymentService.getPaymentResult(orderId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
