package com.auction.system.web.rest;

import com.auction.system.service.OrderPaymentService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/orders")
@PreAuthorize("hasAuthority('ROLE_BIDDER')")
public class BidderOrderController {

    private final OrderPaymentService orderPaymentService;

    public BidderOrderController(OrderPaymentService orderPaymentService) {
        this.orderPaymentService = orderPaymentService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getMyOrders(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q
    ) {
        return ResponseEntity.ok(ApiResponse.success(orderPaymentService.getMyOrders(status, q)));
    }

    @GetMapping("/{orderId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyOrderDetail(@PathVariable("orderId") Long orderId) {
        return ResponseEntity.ok(ApiResponse.success(orderPaymentService.getMyOrderDetail(orderId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
