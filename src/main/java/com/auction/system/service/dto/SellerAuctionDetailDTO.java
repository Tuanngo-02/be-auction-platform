package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;

public class SellerAuctionDetailDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long auctionId;
    private String status;
    private BigDecimal startingPrice;
    private BigDecimal reservePrice;
    private BigDecimal bidIncrement;
    private Instant startAt;
    private Instant endAt;
    private BigDecimal currentPrice;
    private long bidCount;
    private SellerAuctionProductDTO product;
    private AuctionModerationDTO latestModeration;
    private boolean canEdit;
    private boolean canSubmit;
    private boolean canDelete;
    private boolean canRelist;

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public BigDecimal getStartingPrice() {
        return startingPrice;
    }

    public void setStartingPrice(BigDecimal startingPrice) {
        this.startingPrice = startingPrice;
    }

    public BigDecimal getReservePrice() {
        return reservePrice;
    }

    public void setReservePrice(BigDecimal reservePrice) {
        this.reservePrice = reservePrice;
    }

    public BigDecimal getBidIncrement() {
        return bidIncrement;
    }

    public void setBidIncrement(BigDecimal bidIncrement) {
        this.bidIncrement = bidIncrement;
    }

    public Instant getStartAt() {
        return startAt;
    }

    public void setStartAt(Instant startAt) {
        this.startAt = startAt;
    }

    public Instant getEndAt() {
        return endAt;
    }

    public void setEndAt(Instant endAt) {
        this.endAt = endAt;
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

    public SellerAuctionProductDTO getProduct() {
        return product;
    }

    public void setProduct(SellerAuctionProductDTO product) {
        this.product = product;
    }

    public AuctionModerationDTO getLatestModeration() {
        return latestModeration;
    }

    public void setLatestModeration(AuctionModerationDTO latestModeration) {
        this.latestModeration = latestModeration;
    }

    public boolean isCanEdit() {
        return canEdit;
    }

    public void setCanEdit(boolean canEdit) {
        this.canEdit = canEdit;
    }

    public boolean isCanSubmit() {
        return canSubmit;
    }

    public void setCanSubmit(boolean canSubmit) {
        this.canSubmit = canSubmit;
    }

    public boolean isCanDelete() {
        return canDelete;
    }

    public void setCanDelete(boolean canDelete) {
        this.canDelete = canDelete;
    }

    public boolean isCanRelist() {
        return canRelist;
    }

    public void setCanRelist(boolean canRelist) {
        this.canRelist = canRelist;
    }
}
