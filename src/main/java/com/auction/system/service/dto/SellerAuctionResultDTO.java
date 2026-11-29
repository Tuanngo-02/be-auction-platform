package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;

public class SellerAuctionResultDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long auctionId;
    private String status;
    private boolean hasWinner;
    private Long winningBidId;
    private BigDecimal winningPrice;
    private String winnerAlias;
    private Long orderId;
    private String orderStatus;
    private long totalBids;
    private long totalBidders;
    private Instant endAt;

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

    public boolean isHasWinner() {
        return hasWinner;
    }

    public void setHasWinner(boolean hasWinner) {
        this.hasWinner = hasWinner;
    }

    public Long getWinningBidId() {
        return winningBidId;
    }

    public void setWinningBidId(Long winningBidId) {
        this.winningBidId = winningBidId;
    }

    public BigDecimal getWinningPrice() {
        return winningPrice;
    }

    public void setWinningPrice(BigDecimal winningPrice) {
        this.winningPrice = winningPrice;
    }

    public String getWinnerAlias() {
        return winnerAlias;
    }

    public void setWinnerAlias(String winnerAlias) {
        this.winnerAlias = winnerAlias;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getOrderStatus() {
        return orderStatus;
    }

    public void setOrderStatus(String orderStatus) {
        this.orderStatus = orderStatus;
    }

    public long getTotalBids() {
        return totalBids;
    }

    public void setTotalBids(long totalBids) {
        this.totalBids = totalBids;
    }

    public long getTotalBidders() {
        return totalBidders;
    }

    public void setTotalBidders(long totalBidders) {
        this.totalBidders = totalBidders;
    }

    public Instant getEndAt() {
        return endAt;
    }

    public void setEndAt(Instant endAt) {
        this.endAt = endAt;
    }
}
