package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;

public class AuctionBidItemDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long bidId;
    private String bidderAlias;
    private BigDecimal bidAmount;
    private Instant placedAt;
    private String validityStatus;

    public AuctionBidItemDTO() {}

    public AuctionBidItemDTO(Long bidId, String bidderAlias, BigDecimal bidAmount, Instant placedAt, String validityStatus) {
        this.bidId = bidId;
        this.bidderAlias = bidderAlias;
        this.bidAmount = bidAmount;
        this.placedAt = placedAt;
        this.validityStatus = validityStatus;
    }

    public Long getBidId() {
        return bidId;
    }

    public void setBidId(Long bidId) {
        this.bidId = bidId;
    }

    public String getBidderAlias() {
        return bidderAlias;
    }

    public void setBidderAlias(String bidderAlias) {
        this.bidderAlias = bidderAlias;
    }

    public BigDecimal getBidAmount() {
        return bidAmount;
    }

    public void setBidAmount(BigDecimal bidAmount) {
        this.bidAmount = bidAmount;
    }

    public Instant getPlacedAt() {
        return placedAt;
    }

    public void setPlacedAt(Instant placedAt) {
        this.placedAt = placedAt;
    }

    public String getValidityStatus() {
        return validityStatus;
    }

    public void setValidityStatus(String validityStatus) {
        this.validityStatus = validityStatus;
    }
}
