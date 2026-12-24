package com.auction.system.service.dto;

/** Yêu cầu đăng ký tham gia phiên: người dùng phải tích đồng ý quy chế đấu giá. */
public class RegisterAuctionRequestDTO {

    private Boolean agreedToTerms;

    public Boolean getAgreedToTerms() {
        return agreedToTerms;
    }

    public void setAgreedToTerms(Boolean agreedToTerms) {
        this.agreedToTerms = agreedToTerms;
    }
}
