package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class SellerOrderTimelineItemDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String status;
    private Instant time;

    public SellerOrderTimelineItemDTO() {}

    public SellerOrderTimelineItemDTO(String status, Instant time) {
        this.status = status;
        this.time = time;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getTime() {
        return time;
    }

    public void setTime(Instant time) {
        this.time = time;
    }
}
