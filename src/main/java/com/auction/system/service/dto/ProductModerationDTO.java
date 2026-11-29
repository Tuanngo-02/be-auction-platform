package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class ProductModerationDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String decision;
    private String reason;
    private Instant decidedAt;
    private Long adminId;

    public ProductModerationDTO() {}

    public ProductModerationDTO(String decision, String reason, Instant decidedAt, Long adminId) {
        this.decision = decision;
        this.reason = reason;
        this.decidedAt = decidedAt;
        this.adminId = adminId;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public void setDecidedAt(Instant decidedAt) {
        this.decidedAt = decidedAt;
    }

    public Long getAdminId() {
        return adminId;
    }

    public void setAdminId(Long adminId) {
        this.adminId = adminId;
    }
}
