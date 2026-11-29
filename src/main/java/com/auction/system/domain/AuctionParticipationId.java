package com.auction.system.domain;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

public class AuctionParticipationId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long auctionId;
    private Long bidderId;

    public AuctionParticipationId() {}

    public AuctionParticipationId(Long auctionId, Long bidderId) {
        this.auctionId = auctionId;
        this.bidderId = bidderId;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public Long getBidderId() {
        return bidderId;
    }

    public void setBidderId(Long bidderId) {
        this.bidderId = bidderId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AuctionParticipationId other)) {
            return false;
        }
        return Objects.equals(auctionId, other.auctionId) && Objects.equals(bidderId, other.bidderId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(auctionId, bidderId);
    }
}
