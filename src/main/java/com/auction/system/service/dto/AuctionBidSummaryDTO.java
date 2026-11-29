package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

public class AuctionBidSummaryDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private BigDecimal currentPrice;
    private long bidCount;
    private long bidderCount;

    public AuctionBidSummaryDTO() {}

    public AuctionBidSummaryDTO(BigDecimal currentPrice, long bidCount, long bidderCount) {
        this.currentPrice = currentPrice;
        this.bidCount = bidCount;
        this.bidderCount = bidderCount;
    }

    public BigDecimal getCurrentPrice() {
        return currentPrice;
    }

    public void setCurrentPrice(BigDecimal currentPrice) {
        this.currentPrice = currentPrice;
    }

    public long getBidCount() {
        return bidCount;
    }

    public void setBidCount(long bidCount) {
        this.bidCount = bidCount;
    }

    public long getBidderCount() {
        return bidderCount;
    }

    public void setBidderCount(long bidderCount) {
        this.bidderCount = bidderCount;
    }
}
