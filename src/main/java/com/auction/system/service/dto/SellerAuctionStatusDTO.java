package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class SellerAuctionStatusDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long auctionId;
    private String status;

    public SellerAuctionStatusDTO() {}

    public SellerAuctionStatusDTO(Long auctionId, String status) {
        this.auctionId = auctionId;
        this.status = status;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
