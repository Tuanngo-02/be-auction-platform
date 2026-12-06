package com.auction.system.domain;

import jakarta.persistence.*;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

/** Entity map bảng có sẵn `fraud_alert` (không thay đổi schema). */
@Entity
@Table(name = "fraud_alert")
public class FraudAlert implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "auction_id", nullable = false)
    private Long auctionId;

    @Column(name = "abnormal_behavior", nullable = false)
    private String abnormalBehavior;

    @Column(name = "created_at")
    private Instant createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public String getAbnormalBehavior() {
        return abnormalBehavior;
    }

    public void setAbnormalBehavior(String abnormalBehavior) {
        this.abnormalBehavior = abnormalBehavior;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
