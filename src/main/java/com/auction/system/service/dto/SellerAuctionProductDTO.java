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
    private String productName;
    private String brand;
    private String manufactureYear;
    private String origin;
    private String description;
    private String conditionLabel;
    private String sellerName;
    private String sellerVerificationStatus;
    private String sellerReputation;
    private Long sellerId;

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

    public String getConditionLabel() {
        return conditionLabel;
    }

    public void setConditionLabel(String conditionLabel) {
        this.conditionLabel = conditionLabel;
    }

    public String getSellerName() {
        return sellerName;
    }

    public void setSellerName(String sellerName) {
        this.sellerName = sellerName;
    }

    public String getSellerVerificationStatus() {
        return sellerVerificationStatus;
    }

    public void setSellerVerificationStatus(String sellerVerificationStatus) {
        this.sellerVerificationStatus = sellerVerificationStatus;
    }

    public String getSellerReputation() {
        return sellerReputation;
    }

    public void setSellerReputation(String sellerReputation) {
        this.sellerReputation = sellerReputation;
    }

    public Long getSellerId() {
        return sellerId;
    }

    public void setSellerId(Long sellerId) {
        this.sellerId = sellerId;
    }
}
