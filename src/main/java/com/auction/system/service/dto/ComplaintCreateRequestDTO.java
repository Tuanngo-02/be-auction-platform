package com.auction.system.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.Serial;
import java.io.Serializable;

public class ComplaintCreateRequestDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "Loại khiếu nại không được để trống")
    private String complaintType;

    private Long auctionId;

    private Long orderId;

    @NotBlank(message = "Nội dung khiếu nại không được để trống")
    @Size(min = 10, max = 1000, message = "Nội dung khiếu nại phải từ 10 đến 1000 ký tự")
    private String complaintContent;

    public ComplaintCreateRequestDTO() {}

    public String getComplaintType() {
        return complaintType;
    }

    public void setComplaintType(String complaintType) {
        this.complaintType = complaintType;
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

    public String getComplaintContent() {
        return complaintContent;
    }

    public void setComplaintContent(String complaintContent) {
        this.complaintContent = complaintContent;
    }
}
