package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class AuctionModerationDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String actionType;
    private Long adminId;
    private Instant actionTime;
    private String reason;

    public AuctionModerationDTO() {}

    public AuctionModerationDTO(String actionType, Long adminId, Instant actionTime, String reason) {
        this.actionType = actionType;
        this.adminId = adminId;
        this.actionTime = actionTime;
        this.reason = reason;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public Long getAdminId() {
        return adminId;
    }

    public void setAdminId(Long adminId) {
        this.adminId = adminId;
    }

    public Instant getActionTime() {
        return actionTime;
    }

    public void setActionTime(Instant actionTime) {
        this.actionTime = actionTime;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
