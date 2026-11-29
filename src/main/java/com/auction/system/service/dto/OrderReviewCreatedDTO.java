package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class OrderReviewCreatedDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long reviewId;
    private Long orderId;
    private Integer rating;

    public OrderReviewCreatedDTO() {}

    public OrderReviewCreatedDTO(Long reviewId, Long orderId, Integer rating) {
        this.reviewId = reviewId;
        this.orderId = orderId;
        this.rating = rating;
    }

    public Long getReviewId() {
        return reviewId;
    }

    public void setReviewId(Long reviewId) {
        this.reviewId = reviewId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public Integer getRating() {
        return rating;
    }

    public void setRating(Integer rating) {
        this.rating = rating;
    }
}
