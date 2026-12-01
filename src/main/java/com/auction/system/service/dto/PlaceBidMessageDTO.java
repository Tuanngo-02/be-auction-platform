package com.auction.system.service.dto;

import java.math.BigDecimal;

public class PlaceBidMessageDTO {

    private Long bidderId;
    private BigDecimal bidAmount;

    public Long getBidderId() {
        return bidderId;
    }

    public void setBidderId(Long bidderId) {
        this.bidderId = bidderId;
    }

    public BigDecimal getBidAmount() {
        return bidAmount;
    }

    public void setBidAmount(BigDecimal bidAmount) {
        this.bidAmount = bidAmount;
    }
}
