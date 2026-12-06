package com.auction.system.service.dto;

import java.io.Serial;
import java.util.List;

public class AuctionBidListResponseDTO extends PageResponseDTO<AuctionBidItemDTO> {

    @Serial
    private static final long serialVersionUID = 1L;

    private AuctionBidSummaryDTO summary;

    public AuctionBidListResponseDTO() {}

    public AuctionBidListResponseDTO(List<AuctionBidItemDTO> items, long totalElements, int page, int size, AuctionBidSummaryDTO summary) {
        super(items, totalElements, page, size);
        this.summary = summary;
    }

    public AuctionBidSummaryDTO getSummary() {
        return summary;
    }

    public void setSummary(AuctionBidSummaryDTO summary) {
        this.summary = summary;
    }
}
