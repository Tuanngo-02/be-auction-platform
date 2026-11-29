package com.auction.system.web.rest;

import com.auction.system.service.PublicAuctionService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Thông tin công khai của phiên đấu giá cho bidder / khách (GET được permitAll trong SecurityConfiguration). */
@RestController
@RequestMapping("/api/auctions")
public class PublicAuctionController {

    private final PublicAuctionService publicAuctionService;

    public PublicAuctionController(PublicAuctionService publicAuctionService) {
        this.publicAuctionService = publicAuctionService;
    }

    @GetMapping("/{auctionId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAuction(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(publicAuctionService.getAuction(auctionId)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
