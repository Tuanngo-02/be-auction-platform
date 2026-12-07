package com.auction.system.service.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public final class SellerVerificationReviewDTO {

    private SellerVerificationReviewDTO() {}

    public record Summary(Long userId, String fullName, String email, String status) {}

    public record Detail(Summary seller, long revision, String idCardNumber, boolean privateImages, String frontUrl, String backUrl, String reason) {}

    public record Decision(@NotNull DecisionStatus status, @NotNull @PositiveOrZero Long revision, @Size(max = 500) String reason) {}

    public enum DecisionStatus {
        VERIFIED,
        REJECTED,
    }
}
