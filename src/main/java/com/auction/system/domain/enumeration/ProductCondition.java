package com.auction.system.domain.enumeration;

import java.util.Locale;
import java.util.Optional;

public enum ProductCondition {
    NEW("Mới 100% nguyên hộp", "Chưa qua sử dụng, fullbox", true),
    LIKE_NEW("Đã qua sử dụng (Like New 99%)", "Hoàn hảo như mới", true),
    USED("Đã qua sử dụng (95%)", "Có vết xước dăm nhẹ", true),
    ANTIQUE("Cổ vật nguyên bản", "Đã qua giám định lịch sử", true),
    /** Giữ lại để tương thích dữ liệu cũ; không hiển thị trong form đăng tải. */
    DAMAGED("Hư hỏng", "Có hư hỏng cần lưu ý", false);

    private final String label;
    private final String description;
    private final boolean selectable;

    ProductCondition(String label, String description, boolean selectable) {
        this.label = label;
        this.description = description;
        this.selectable = selectable;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public boolean isSelectable() {
        return selectable;
    }

    public static Optional<ProductCondition> fromCode(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(ProductCondition.valueOf(code.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
