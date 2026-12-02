package com.auction.system.web.rest;

import com.auction.system.service.ReportService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.ReportAuctionRequestDTO;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auctions")
@PreAuthorize("hasAuthority('ROLE_BIDDER')")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @PostMapping("/{auctionId:\\d+}/reports")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reportAuction(
        @PathVariable("auctionId") Long auctionId,
        @Valid @RequestBody ReportAuctionRequestDTO req
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(reportService.reportAuction(auctionId, req)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
