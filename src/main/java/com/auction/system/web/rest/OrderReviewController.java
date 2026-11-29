package com.auction.system.web.rest;

import com.auction.system.service.OrderReviewService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.OrderMyReviewDTO;
import com.auction.system.service.dto.OrderReviewCreateRequestDTO;
import com.auction.system.service.dto.OrderReviewCreatedDTO;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders/{orderId:\\d+}/reviews")
@PreAuthorize("isAuthenticated()")
public class OrderReviewController {

    private final OrderReviewService orderReviewService;

    public OrderReviewController(OrderReviewService orderReviewService) {
        this.orderReviewService = orderReviewService;
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<OrderMyReviewDTO>> getMyReview(@PathVariable("orderId") Long orderId) {
        return ResponseEntity.ok(ApiResponse.success(orderReviewService.getMyReview(orderId)));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<OrderReviewCreatedDTO>> createReview(
        @PathVariable("orderId") Long orderId,
        @Valid @RequestBody OrderReviewCreateRequestDTO req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(orderReviewService.createReview(orderId, req)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
