package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SellerProductService;
import com.auction.system.service.dto.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/seller/products")
@PreAuthorize("hasAuthority('ROLE_SELLER')")
public class SellerProductController {

    private final SellerProductService sellerProductService;

    public SellerProductController(SellerProductService sellerProductService) {
        this.sellerProductService = sellerProductService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponseDTO<SellerProductListItemDTO>>> listMyProducts(
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "categoryId", required = false) Long categoryId,
        @RequestParam(value = "approvalStatus", required = false) String approvalStatus,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerProductService.listMyProducts(keyword, categoryId, approvalStatus, page, size)));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<SellerProductStatusDTO>> createProduct(@Valid @RequestBody SellerProductRequestDTO req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(sellerProductService.createProduct(req)));
    }

    @GetMapping("/{productId}")
    public ResponseEntity<ApiResponse<SellerProductDetailDTO>> getProductDetail(@PathVariable("productId") Long productId) {
        return ResponseEntity.ok(ApiResponse.success(sellerProductService.getProductDetail(productId)));
    }

    @PutMapping("/{productId}")
    public ResponseEntity<ApiResponse<SellerProductStatusDTO>> updateProduct(
        @PathVariable("productId") Long productId,
        @Valid @RequestBody SellerProductRequestDTO req
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerProductService.updateProduct(productId, req)));
    }

    @DeleteMapping("/{productId}/images/{imageId}")
    public ResponseEntity<ApiResponse<Void>> deleteProductImage(
        @PathVariable("productId") Long productId,
        @PathVariable("imageId") Long imageId
    ) {
        sellerProductService.deleteProductImage(productId, imageId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @DeleteMapping("/{productId}")
    public ResponseEntity<ApiResponse<Void>> deleteProduct(@PathVariable("productId") Long productId) {
        sellerProductService.deleteProduct(productId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @PostMapping("/{productId}/resubmit")
    public ResponseEntity<ApiResponse<SellerProductStatusDTO>> resubmitProduct(
        @PathVariable("productId") Long productId,
        @Valid @RequestBody(required = false) ResubmitProductRequestDTO req
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerProductService.resubmitProduct(productId, req)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
