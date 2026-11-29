package com.auction.system.service;

import java.util.ArrayList;
import java.util.List;
import org.apache.commons.lang3.StringUtils;

/**
 * Đóng gói / tách thông tin chi tiết sản phẩm trong cột có sẵn {@code product.product_information}
 * (bảng product không có cột tên, thương hiệu, năm sản xuất, xuất xứ, mô tả riêng — giữ nguyên DB).
 *
 * <pre>
 * Dòng 1 : tên sản phẩm
 * Dòng 2 : "Thương hiệu: X | Năm sản xuất: Y | Xuất xứ: Z"   (chỉ các mục có giá trị; bỏ cả dòng nếu trống)
 * Dòng 3 : "---"
 * Còn lại: mô tả chi tiết
 * </pre>
 * Dữ liệu cũ không theo định dạng: dòng đầu là tên, phần còn lại là mô tả.
 */
public final class ProductInfoFormat {

    static final String SEPARATOR = "---";
    private static final String BRAND = "Thương hiệu: ";
    private static final String YEAR = "Năm sản xuất: ";
    private static final String ORIGIN = "Xuất xứ: ";

    private ProductInfoFormat() {}

    public record Parts(String name, String brand, String manufactureYear, String origin, String description) {}

    public static String compose(String name, String brand, String manufactureYear, String origin, String description) {
        StringBuilder sb = new StringBuilder(StringUtils.trimToEmpty(name));
        List<String> meta = new ArrayList<>();
        if (StringUtils.isNotBlank(brand)) {
            meta.add(BRAND + oneLine(brand));
        }
        if (StringUtils.isNotBlank(manufactureYear)) {
            meta.add(YEAR + oneLine(manufactureYear));
        }
        if (StringUtils.isNotBlank(origin)) {
            meta.add(ORIGIN + oneLine(origin));
        }
        if (!meta.isEmpty()) {
            sb.append('\n').append(String.join(" | ", meta));
        }
        sb.append('\n').append(SEPARATOR).append('\n').append(StringUtils.trimToEmpty(description));
        return sb.toString();
    }

    public static Parts parse(String info) {
        if (info == null) {
            return new Parts(null, null, null, null, null);
        }
        String normalized = info.replace("\r\n", "\n");
        String[] lines = normalized.split("\n", -1);
        String name = lines[0].trim();
        int sepIndex = -1;
        for (int i = 1; i < lines.length && i <= 2; i++) {
            if (SEPARATOR.equals(lines[i].trim())) {
                sepIndex = i;
                break;
            }
        }
        if (sepIndex < 0) {
            String rest = lines.length > 1 ? normalized.substring(normalized.indexOf('\n') + 1).trim() : "";
            return new Parts(name, null, null, null, rest);
        }
        String brand = null;
        String year = null;
        String origin = null;
        if (sepIndex == 2) {
            for (String part : lines[1].split("\\|")) {
                String p = part.trim();
                if (p.startsWith(BRAND)) {
                    brand = p.substring(BRAND.length()).trim();
                } else if (p.startsWith(YEAR)) {
                    year = p.substring(YEAR.length()).trim();
                } else if (p.startsWith(ORIGIN)) {
                    origin = p.substring(ORIGIN.length()).trim();
                }
            }
        }
        StringBuilder desc = new StringBuilder();
        for (int i = sepIndex + 1; i < lines.length; i++) {
            if (desc.length() > 0) {
                desc.append('\n');
            }
            desc.append(lines[i]);
        }
        return new Parts(name, brand, year, origin, desc.toString().trim());
    }

    private static String oneLine(String value) {
        return value.replaceAll("[\\r\\n|]+", " ").trim();
    }
}
