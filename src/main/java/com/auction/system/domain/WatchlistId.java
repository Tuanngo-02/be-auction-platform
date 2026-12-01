package com.auction.system.domain;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

public class WatchlistId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long userId;
    private Long auctionId;

    public WatchlistId() {}

    public WatchlistId(Long userId, Long auctionId) {
        this.userId = userId;
        this.auctionId = auctionId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof WatchlistId that)) return false;
        return Objects.equals(userId, that.userId) && Objects.equals(auctionId, that.auctionId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, auctionId);
    }
}
