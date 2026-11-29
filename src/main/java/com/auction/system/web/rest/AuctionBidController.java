package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SellerAuctionService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.AuctionBidListResponseDTO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auctions")
public class AuctionBidController {

    private final SellerAuctionService sellerAuctionService;

    public AuctionBidController(SellerAuctionService sellerAuctionService) {
        this.sellerAuctionService = sellerAuctionService;
    }

    @GetMapping("/{auctionId}/bids")
    @PreAuthorize("hasAnyAuthority('ROLE_SELLER', 'ROLE_AUCTION_ADMIN', 'ROLE_SUPER_ADMIN')")
    public ResponseEntity<ApiResponse<AuctionBidListResponseDTO>> getAuctionBids(
        @PathVariable("auctionId") Long auctionId,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerAuctionService.getAuctionBids(auctionId, page, size)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
