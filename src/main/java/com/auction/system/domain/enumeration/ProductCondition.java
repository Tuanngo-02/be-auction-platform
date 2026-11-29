package com.auction.system.domain.enumeration;

import java.util.Locale;
import java.util.Optional;

public enum ProductCondition {
    NEW("Mới"),
    LIKE_NEW("Như mới"),
    USED("Đã qua sử dụng"),
    DAMAGED("Hư hỏng");

    private final String label;

    ProductCondition(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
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
