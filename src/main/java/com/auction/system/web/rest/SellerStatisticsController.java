package com.auction.system.web.rest;

import com.auction.system.service.SellerStatisticsService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.SellerStatisticsDTO;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/seller/statistics")
@PreAuthorize("hasAuthority('ROLE_SELLER')")
public class SellerStatisticsController {

    private final SellerStatisticsService sellerStatisticsService;

    public SellerStatisticsController(SellerStatisticsService sellerStatisticsService) {
        this.sellerStatisticsService = sellerStatisticsService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<SellerStatisticsDTO>> getStatistics(
        @RequestParam(value = "fromDate", required = false) String fromDate,
        @RequestParam(value = "toDate", required = false) String toDate
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerStatisticsService.getStatistics(fromDate, toDate)));
    }
}
