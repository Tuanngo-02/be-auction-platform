package com.auction.system.service.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.Serial;
import java.io.Serializable;

public class ProductImageDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long imageId;
    private String imageUrl;

    @JsonProperty("isAiGenerated")
    private Boolean isAiGenerated;

    public ProductImageDTO() {}

    public ProductImageDTO(Long imageId, String imageUrl, Boolean isAiGenerated) {
        this.imageId = imageId;
        this.imageUrl = imageUrl;
        this.isAiGenerated = isAiGenerated;
    }

    public Long getImageId() {
        return imageId;
    }

    public void setImageId(Long imageId) {
        this.imageId = imageId;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    @JsonProperty("isAiGenerated")
    public Boolean getIsAiGenerated() {
        return isAiGenerated;
    }

    @JsonProperty("isAiGenerated")
    public void setIsAiGenerated(Boolean isAiGenerated) {
        this.isAiGenerated = isAiGenerated;
    }
}
