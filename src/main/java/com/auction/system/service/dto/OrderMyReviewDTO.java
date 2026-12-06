package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class OrderMyReviewDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long orderId;
    private boolean canReview;
    private String reason;
    private OrderReviewItemDTO review;
    private OrderReviewCounterpartDTO counterpart;

    public OrderMyReviewDTO() {}

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public boolean isCanReview() {
        return canReview;
    }

    public void setCanReview(boolean canReview) {
        this.canReview = canReview;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public OrderReviewItemDTO getReview() {
        return review;
    }

    public void setReview(OrderReviewItemDTO review) {
        this.review = review;
    }

    public OrderReviewCounterpartDTO getCounterpart() {
        return counterpart;
    }

    public void setCounterpart(OrderReviewCounterpartDTO counterpart) {
        this.counterpart = counterpart;
    }
}
