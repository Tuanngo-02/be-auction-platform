package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

public class SellerAuctionProductDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long productId;
    private String productInformation;
    private String categoryName;
    private String condition;
    private String approvalStatus;
    private List<SellerAuctionProductImageDTO> images;

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public String getProductInformation() {
        return productInformation;
    }

    public void setProductInformation(String productInformation) {
        this.productInformation = productInformation;
    }

    public String getCategoryName() {
        return categoryName;
    }

    public void setCategoryName(String categoryName) {
        this.categoryName = categoryName;
    }

    public String getCondition() {
        return condition;
    }

    public void setCondition(String condition) {
        this.condition = condition;
    }

    public String getApprovalStatus() {
        return approvalStatus;
    }

    public void setApprovalStatus(String approvalStatus) {
        this.approvalStatus = approvalStatus;
    }

    public List<SellerAuctionProductImageDTO> getImages() {
        return images;
    }

    public void setImages(List<SellerAuctionProductImageDTO> images) {
        this.images = images;
    }
}
