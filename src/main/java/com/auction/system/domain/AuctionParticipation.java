package com.auction.system.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "auction_participation")
@IdClass(AuctionParticipationId.class)
public class AuctionParticipation implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @NotNull
    @Column(name = "auction_id", nullable = false)
    private Long auctionId;

    @Id
    @NotNull
    @Column(name = "bidder_id", nullable = false)
    private Long bidderId;

    @NotNull
    @Size(max = 30)
    @Column(name = "eligibility_status", length = 30, nullable = false)
    private String eligibilityStatus = "ELIGIBLE";

    /** Thời điểm đồng ý quy chế đấu giá ở lần đăng ký gần nhất; null với dữ liệu cũ. */
    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;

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

    public String getEligibilityStatus() {
        return eligibilityStatus;
    }

    public void setEligibilityStatus(String eligibilityStatus) {
        this.eligibilityStatus = eligibilityStatus;
    }

    public Instant getTermsAcceptedAt() {
        return termsAcceptedAt;
    }

    public void setTermsAcceptedAt(Instant termsAcceptedAt) {
        this.termsAcceptedAt = termsAcceptedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AuctionParticipation other)) {
            return false;
        }
        return (
            auctionId != null && bidderId != null && Objects.equals(auctionId, other.auctionId) && Objects.equals(bidderId, other.bidderId)
        );
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return (
            "AuctionParticipation{auctionId=" + auctionId + ", bidderId=" + bidderId + ", eligibilityStatus='" + eligibilityStatus + "'}"
        );
    }
}
