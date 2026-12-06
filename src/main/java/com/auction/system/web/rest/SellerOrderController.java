package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SellerOrderService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import com.auction.system.service.dto.SellerOrderDetailDTO;
import com.auction.system.service.dto.SellerOrderListItemDTO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/seller/orders")
@PreAuthorize("hasAuthority('ROLE_SELLER')")
public class SellerOrderController {

    private final SellerOrderService sellerOrderService;

    public SellerOrderController(SellerOrderService sellerOrderService) {
        this.sellerOrderService = sellerOrderService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponseDTO<SellerOrderListItemDTO>>> listMyOrders(
        @RequestParam(value = "orderStatus", required = false) String orderStatus,
        @RequestParam(value = "paymentStatus", required = false) String paymentStatus,
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerOrderService.listMyOrders(orderStatus, paymentStatus, keyword, page, size)));
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<ApiResponse<SellerOrderDetailDTO>> getOrderDetail(@PathVariable("orderId") Long orderId) {
        return ResponseEntity.ok(ApiResponse.success(sellerOrderService.getOrderDetail(orderId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
