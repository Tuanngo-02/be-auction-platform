package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class OrderReviewItemDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long reviewId;
    private Integer rating;
    private String reviewContent;
    private Instant createdAt;

    public OrderReviewItemDTO() {}

    public OrderReviewItemDTO(Long reviewId, Integer rating, String reviewContent, Instant createdAt) {
        this.reviewId = reviewId;
        this.rating = rating;
        this.reviewContent = reviewContent;
        this.createdAt = createdAt;
    }

    public Long getReviewId() {
        return reviewId;
    }

    public void setReviewId(Long reviewId) {
        this.reviewId = reviewId;
    }

    public Integer getRating() {
        return rating;
    }

    public void setRating(Integer rating) {
        this.rating = rating;
    }

    public String getReviewContent() {
        return reviewContent;
    }

    public void setReviewContent(String reviewContent) {
        this.reviewContent = reviewContent;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
