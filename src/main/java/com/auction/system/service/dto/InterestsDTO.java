package com.auction.system.service.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * Sở thích người dùng chọn lần đầu (hoặc sửa trong trang hồ sơ).
 * {@code status}: DONE (đã chọn), SKIPPED (bỏ qua, không hỏi lại), null (chưa từng được hỏi).
 */
public class InterestsDTO {

    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_SKIPPED = "SKIPPED";

    private List<Long> categoryIds = new ArrayList<>();
    private String keywords;
    private String status;

    public InterestsDTO() {}

    public InterestsDTO(List<Long> categoryIds, String keywords, String status) {
        this.categoryIds = categoryIds != null ? new ArrayList<>(categoryIds) : new ArrayList<>();
        this.keywords = keywords;
        this.status = status;
    }

    public List<Long> getCategoryIds() {
        return categoryIds;
    }

    public void setCategoryIds(List<Long> categoryIds) {
        this.categoryIds = categoryIds;
    }

    public String getKeywords() {
        return keywords;
    }

    public void setKeywords(String keywords) {
        this.keywords = keywords;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
