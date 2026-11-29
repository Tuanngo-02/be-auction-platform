package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class ComplaintDisputeDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long disputeId;
    private String resolution;
    private Instant createdAt;

    public ComplaintDisputeDTO() {}

    public ComplaintDisputeDTO(Long disputeId, String resolution, Instant createdAt) {
        this.disputeId = disputeId;
        this.resolution = resolution;
        this.createdAt = createdAt;
    }

    public Long getDisputeId() {
        return disputeId;
    }

    public void setDisputeId(Long disputeId) {
        this.disputeId = disputeId;
    }

    public String getResolution() {
        return resolution;
    }

    public void setResolution(String resolution) {
        this.resolution = resolution;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
