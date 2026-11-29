package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class SellerAuctionStatusCountDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String status;
    private long count;

    public SellerAuctionStatusCountDTO() {}

    public SellerAuctionStatusCountDTO(String status, long count) {
        this.status = status;
        this.count = count;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public long getCount() {
        return count;
    }

    public void setCount(long count) {
        this.count = count;
    }
}
