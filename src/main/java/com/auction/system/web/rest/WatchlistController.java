package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.WatchlistService;
import com.auction.system.service.dto.ApiResponse;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/watchlist")
@PreAuthorize("hasAuthority('ROLE_BIDDER')")
public class WatchlistController {

    private final WatchlistService watchlistService;

    public WatchlistController(WatchlistService watchlistService) {
        this.watchlistService = watchlistService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getMyWatchlist() {
        return ResponseEntity.ok(ApiResponse.success(watchlistService.getMyWatchlist()));
    }

    @PostMapping("/{auctionId:\\d+}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addWatchlist(@PathVariable("auctionId") Long auctionId) {
        return ResponseEntity.ok(ApiResponse.success(watchlistService.addWatchlist(auctionId)));
    }

    @DeleteMapping("/{auctionId:\\d+}")
    public ResponseEntity<ApiResponse<Void>> removeWatchlist(@PathVariable("auctionId") Long auctionId) {
        watchlistService.removeWatchlist(auctionId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
