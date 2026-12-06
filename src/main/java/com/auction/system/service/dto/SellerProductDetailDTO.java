package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class SellerProductDetailDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long productId;
    private String productName;
    private String brand;
    private String manufactureYear;
    private String origin;
    private String description;
    private java.util.Map<String, Object> autoAuction;
    private String productInformation;
    private Long categoryId;
    private String categoryName;
    private String condition;
    private Instant createdAt;
    private String aiCheckStatus;
    private List<ProductImageDTO> images = new ArrayList<>();
    private String approvalStatus;
    private ProductModerationDTO latestModeration;
    private boolean canEdit;
    private boolean canResubmit;
    private Long linkedAuctionId;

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

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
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

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public String getAiCheckStatus() {
        return aiCheckStatus;
    }

    public void setAiCheckStatus(String aiCheckStatus) {
        this.aiCheckStatus = aiCheckStatus;
    }

    public List<ProductImageDTO> getImages() {
        return images;
    }

    public void setImages(List<ProductImageDTO> images) {
        this.images = images;
    }

    public String getApprovalStatus() {
        return approvalStatus;
    }

    public void setApprovalStatus(String approvalStatus) {
        this.approvalStatus = approvalStatus;
    }

    public ProductModerationDTO getLatestModeration() {
        return latestModeration;
    }

    public void setLatestModeration(ProductModerationDTO latestModeration) {
        this.latestModeration = latestModeration;
    }

    public boolean isCanEdit() {
        return canEdit;
    }

    public void setCanEdit(boolean canEdit) {
        this.canEdit = canEdit;
    }

    public boolean isCanResubmit() {
        return canResubmit;
    }

    public void setCanResubmit(boolean canResubmit) {
        this.canResubmit = canResubmit;
    }

    public Long getLinkedAuctionId() {
        return linkedAuctionId;
    }

    public void setLinkedAuctionId(Long linkedAuctionId) {
        this.linkedAuctionId = linkedAuctionId;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public String getBrand() {
        return brand;
    }

    public void setBrand(String brand) {
        this.brand = brand;
    }

    public String getManufactureYear() {
        return manufactureYear;
    }

    public void setManufactureYear(String manufactureYear) {
        this.manufactureYear = manufactureYear;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public java.util.Map<String, Object> getAutoAuction() {
        return autoAuction;
    }

    public void setAutoAuction(java.util.Map<String, Object> autoAuction) {
        this.autoAuction = autoAuction;
    }
}
