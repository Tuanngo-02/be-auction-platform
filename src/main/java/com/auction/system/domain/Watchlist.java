package com.auction.system.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import java.io.Serial;
import java.io.Serializable;

@Entity
@Table(name = "watchlist")
@IdClass(WatchlistId.class)
public class Watchlist implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @NotNull
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Id
    @NotNull
    @Column(name = "auction_id", nullable = false)
    private Long auctionId;

    public Watchlist() {}

    public Watchlist(Long userId, Long auctionId) {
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
}
