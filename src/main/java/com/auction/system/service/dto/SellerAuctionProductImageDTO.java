package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class SellerAuctionProductImageDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long imageId;
    private String imageUrl;

    public SellerAuctionProductImageDTO() {}

    public SellerAuctionProductImageDTO(Long imageId, String imageUrl) {
        this.imageId = imageId;
        this.imageUrl = imageUrl;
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
}
