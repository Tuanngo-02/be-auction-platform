package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class ComplaintCreatedDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long complaintId;
    private String status;

    public ComplaintCreatedDTO() {}

    public ComplaintCreatedDTO(Long complaintId, String status) {
        this.complaintId = complaintId;
        this.status = status;
    }

    public Long getComplaintId() {
        return complaintId;
    }

    public void setComplaintId(Long complaintId) {
        this.complaintId = complaintId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
