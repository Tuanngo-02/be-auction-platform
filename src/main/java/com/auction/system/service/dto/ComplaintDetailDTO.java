package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.List;

public class ComplaintDetailDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long complaintId;
    private String complaintType;
    private String complaintContent;
    private Long auctionId;
    private Long orderId;
    private String status;
    private Instant createdAt;
    private boolean supportAdminAssigned;
    private List<ComplaintNotificationItemDTO> responses;
    private List<ComplaintNotificationItemDTO> evidenceRequests;
    private List<Object> evidences;
    private ComplaintDisputeDTO dispute;

    public ComplaintDetailDTO() {}

    public Long getComplaintId() {
        return complaintId;
    }

    public void setComplaintId(Long complaintId) {
        this.complaintId = complaintId;
    }

    public String getComplaintType() {
        return complaintType;
    }

    public void setComplaintType(String complaintType) {
        this.complaintType = complaintType;
    }

    public String getComplaintContent() {
        return complaintContent;
    }

    public void setComplaintContent(String complaintContent) {
        this.complaintContent = complaintContent;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public boolean isSupportAdminAssigned() {
        return supportAdminAssigned;
    }

    public void setSupportAdminAssigned(boolean supportAdminAssigned) {
        this.supportAdminAssigned = supportAdminAssigned;
    }

    public List<ComplaintNotificationItemDTO> getResponses() {
        return responses;
    }

    public void setResponses(List<ComplaintNotificationItemDTO> responses) {
        this.responses = responses;
    }

    public List<ComplaintNotificationItemDTO> getEvidenceRequests() {
        return evidenceRequests;
    }

    public void setEvidenceRequests(List<ComplaintNotificationItemDTO> evidenceRequests) {
        this.evidenceRequests = evidenceRequests;
    }

    public List<Object> getEvidences() {
        return evidences;
    }

    public void setEvidences(List<Object> evidences) {
        this.evidences = evidences;
    }

    public ComplaintDisputeDTO getDispute() {
        return dispute;
    }

    public void setDispute(ComplaintDisputeDTO dispute) {
        this.dispute = dispute;
    }
}
