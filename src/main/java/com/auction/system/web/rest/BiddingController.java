package com.auction.system.web.rest;

import com.auction.system.service.BiddingService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.ConfirmDepositRequestDTO;
import com.auction.system.service.dto.RegisterAuctionRequestDTO;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@PreAuthorize("hasAuthority('ROLE_BIDDER')")
public class BiddingController {

    private final BiddingService biddingService;

    public BiddingController(BiddingService biddingService) {
        this.biddingService = biddingService;
    }

    @PostMapping("/auctions/{auctionId}/register")
    public ResponseEntity<ApiResponse<Map<String, Object>>> registerForAuction(
        @PathVariable("auctionId") Long auctionId,
        @RequestBody(required = false) RegisterAuctionRequestDTO req
    ) {
        boolean agreedToTerms = req != null && Boolean.TRUE.equals(req.getAgreedToTerms());
        return ResponseEntity.ok(ApiResponse.success(biddingService.registerForAuction(auctionId, agreedToTerms)));
    }

    @PostMapping("/auctions/{auctionId}/cancel-registration")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancelAuctionRegistration(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(biddingService.cancelAuctionRegistration(auctionId)));
    }

    @PostMapping("/auctions/{auctionId}/deposit")
    public ResponseEntity<ApiResponse<Map<String, Object>>> confirmDeposit(
        @PathVariable("auctionId") Long auctionId,
        @Valid @RequestBody ConfirmDepositRequestDTO req
    ) {
        return ResponseEntity.ok(ApiResponse.success(biddingService.confirmDeposit(auctionId, req.getAmount())));
    }

    @GetMapping("/me/auctions/participated")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyParticipatedAuctions(
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(biddingService.getMyParticipatedAuctions(status, page, size)));
    }

    @GetMapping("/me/bids")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyBidHistory(
        @RequestParam(value = "auctionId", required = false) Long auctionId
    ) {
        return ResponseEntity.ok(ApiResponse.success(biddingService.getMyBidHistory(auctionId)));
    }

    @GetMapping("/auctions/{auctionId}/my-bids")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getAuctionBidsForUser(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(biddingService.getAuctionBidsForUser(auctionId)));
    }

    @GetMapping("/me/auction-results")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getMyAuctionResults() {
        return ResponseEntity.ok(ApiResponse.success(biddingService.getMyAuctionResults()));
    }
}
