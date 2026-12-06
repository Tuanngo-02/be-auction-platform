package com.auction.system.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import java.io.Serial;
import java.io.Serializable;

@Entity
@Table(name = "auction_result")
public class AuctionResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @NotNull
    @Column(name = "auction_id", nullable = false)
    private Long auctionId;

    @Column(name = "winning_bid_id", unique = true)
    private Long winningBidId;

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public Long getWinningBidId() {
        return winningBidId;
    }

    public void setWinningBidId(Long winningBidId) {
        this.winningBidId = winningBidId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AuctionResult other)) {
            return false;
        }
        return auctionId != null && auctionId.equals(other.auctionId);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "AuctionResult{auctionId=" + auctionId + ", winningBidId=" + winningBidId + "}";
    }
}
