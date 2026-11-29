package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class SellerProductStatusDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long productId;
    private String approvalStatus;

    public SellerProductStatusDTO() {}

    public SellerProductStatusDTO(Long productId, String approvalStatus) {
        this.productId = productId;
        this.approvalStatus = approvalStatus;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public String getApprovalStatus() {
        return approvalStatus;
    }

    public void setApprovalStatus(String approvalStatus) {
        this.approvalStatus = approvalStatus;
    }
}
