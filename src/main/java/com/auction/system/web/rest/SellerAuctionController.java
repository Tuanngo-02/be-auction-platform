package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SellerAuctionService;
import com.auction.system.service.dto.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/seller/auctions")
@PreAuthorize("hasAuthority('ROLE_SELLER')")
public class SellerAuctionController {

    private final SellerAuctionService sellerAuctionService;

    public SellerAuctionController(SellerAuctionService sellerAuctionService) {
        this.sellerAuctionService = sellerAuctionService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponseDTO<SellerAuctionListItemDTO>>> listMyAuctions(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerAuctionService.listMyAuctions(status, keyword, page, size)));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<SellerAuctionStatusDTO>> createAuction(@Valid @RequestBody SellerAuctionCreateRequestDTO req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(sellerAuctionService.createAuction(req)));
    }

    @GetMapping("/{auctionId}")
    public ResponseEntity<ApiResponse<SellerAuctionDetailDTO>> getAuctionDetail(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(sellerAuctionService.getAuctionDetail(auctionId)));
    }

    @PutMapping("/{auctionId}")
    public ResponseEntity<ApiResponse<SellerAuctionStatusDTO>> updateAuction(
        @PathVariable("auctionId") Long auctionId,
        @Valid @RequestBody SellerAuctionUpdateRequestDTO req
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerAuctionService.updateAuction(auctionId, req)));
    }

    @PostMapping("/{auctionId}/submit")
    public ResponseEntity<ApiResponse<SellerAuctionStatusDTO>> submitAuction(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(sellerAuctionService.submitAuction(auctionId)));
    }

    @DeleteMapping("/{auctionId}")
    public ResponseEntity<ApiResponse<Void>> deleteAuction(@PathVariable("auctionId") Long auctionId) {
        sellerAuctionService.deleteAuction(auctionId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @GetMapping("/{auctionId}/result")
    public ResponseEntity<ApiResponse<SellerAuctionResultDTO>> getAuctionResult(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(sellerAuctionService.getAuctionResult(auctionId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
