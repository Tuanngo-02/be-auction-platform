package com.auction.system.service;

import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Tiện ích nhận diện vi phạm ràng buộc DB cụ thể (ví dụ unique constraint) để dịch sang lỗi nghiệp vụ thân thiện.
 */
final class ConstraintViolationUtils {

    private ConstraintViolationUtils() {}

    /** true nếu chuỗi nguyên nhân của {@code ex} nhắc tới tên ràng buộc {@code constraintName} (không phân biệt hoa thường). */
    static boolean isViolationOf(DataIntegrityViolationException ex, String constraintName) {
        String needle = constraintName.toLowerCase(Locale.ROOT);
        Throwable current = ex;
        int depth = 0;
        while (current != null && depth++ < 10) {
            if (current instanceof org.hibernate.exception.ConstraintViolationException cve) {
                String name = cve.getConstraintName();
                if (name != null && name.toLowerCase(Locale.ROOT).contains(needle)) {
                    return true;
                }
            }
            String message = current.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return false;
    }
}
