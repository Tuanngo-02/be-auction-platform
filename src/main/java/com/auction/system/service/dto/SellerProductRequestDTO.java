package com.auction.system.service.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Yêu cầu tạo / sửa sản phẩm của Seller (SEL-02, SEL-04).
 * <p>
 * Form mới gửi các trường có cấu trúc ({@code productName}, {@code brand}, {@code manufactureYear}, {@code origin},
 * {@code description}); BE đóng gói vào cột {@code product_information}. Trường {@code productInformation} cũ vẫn được
 * chấp nhận khi không gửi {@code productName} (tương thích ngược).
 */
public class SellerProductRequestDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Size(max = 4000, message = "Thông tin sản phẩm không được vượt quá 4000 ký tự")
    private String productInformation;

    @Size(max = 200, message = "Tên sản phẩm không được vượt quá 200 ký tự")
    private String productName;

    @Size(max = 100, message = "Thương hiệu không được vượt quá 100 ký tự")
    private String brand;

    @Size(max = 20, message = "Năm sản xuất không được vượt quá 20 ký tự")
    private String manufactureYear;

    @Size(max = 100, message = "Xuất xứ không được vượt quá 100 ký tự")
    private String origin;

    @Size(max = 3000, message = "Mô tả chi tiết không được vượt quá 3000 ký tự")
    private String description;

    @NotNull(message = "Danh mục sản phẩm không được để trống")
    private Long categoryId;

    @NotBlank(message = "Tình trạng sản phẩm không được để trống")
    private String condition;

    /** Tối đa 10 ảnh mỗi lần gửi (khớp MAX_IMAGES của FE); tổng số ảnh của sản phẩm được kiểm tra thêm ở service. */
    @Size(max = 10, message = "Mỗi sản phẩm chỉ được tối đa 10 ảnh")
    private List<String> imageUrls;

    /** true = "Lưu nháp sản phẩm" (approval_status = DRAFT, chưa gửi kiểm duyệt). */
    private Boolean saveAsDraft;

    /** Tùy chọn tạo phiên đấu giá tự động sau khi sản phẩm được duyệt (chỉ dùng khi tạo mới). */
    @Valid
    private AutoAuctionRequest autoAuction;

    public static class AutoAuctionRequest implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Boolean enabled;
        /** Chỉ hỗ trợ ENGLISH (đấu giá Anh tăng dần). */
        private String auctionType;
        private BigDecimal startingPrice;
        private BigDecimal reservePrice;
        private BigDecimal bidIncrement;
        /** 24, 48 hoặc 72. */
        private Integer durationHours;
        /** AFTER_APPROVAL hoặc SCHEDULED. */
        private String startMode;
        private Instant startAt;

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public String getAuctionType() {
            return auctionType;
        }

        public void setAuctionType(String auctionType) {
            this.auctionType = auctionType;
        }

        public BigDecimal getStartingPrice() {
            return startingPrice;
        }

        public void setStartingPrice(BigDecimal startingPrice) {
            this.startingPrice = startingPrice;
        }

        public BigDecimal getReservePrice() {
            return reservePrice;
        }

        public void setReservePrice(BigDecimal reservePrice) {
            this.reservePrice = reservePrice;
        }

        public BigDecimal getBidIncrement() {
            return bidIncrement;
        }

        public void setBidIncrement(BigDecimal bidIncrement) {
            this.bidIncrement = bidIncrement;
        }

        public Integer getDurationHours() {
            return durationHours;
        }

        public void setDurationHours(Integer durationHours) {
            this.durationHours = durationHours;
        }

        public String getStartMode() {
            return startMode;
        }

        public void setStartMode(String startMode) {
            this.startMode = startMode;
        }

        public Instant getStartAt() {
            return startAt;
        }

        public void setStartAt(Instant startAt) {
            this.startAt = startAt;
        }
    }

    public String getProductInformation() {
        return productInformation;
    }

    public void setProductInformation(String productInformation) {
        this.productInformation = productInformation;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public String getBrand() {
        return brand;
    }

    public void setBrand(String brand) {
        this.brand = brand;
    }

    public String getManufactureYear() {
        return manufactureYear;
    }

    public void setManufactureYear(String manufactureYear) {
        this.manufactureYear = manufactureYear;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getCategoryId() {
        return categoryId;
    }

    public void setCategoryId(Long categoryId) {
        this.categoryId = categoryId;
    }

    public String getCondition() {
        return condition;
    }

    public void setCondition(String condition) {
        this.condition = condition;
    }

    public List<String> getImageUrls() {
        return imageUrls;
    }

    public void setImageUrls(List<String> imageUrls) {
        this.imageUrls = imageUrls;
    }

    public Boolean getSaveAsDraft() {
        return saveAsDraft;
    }

    public void setSaveAsDraft(Boolean saveAsDraft) {
        this.saveAsDraft = saveAsDraft;
    }

    public AutoAuctionRequest getAutoAuction() {
        return autoAuction;
    }

    public void setAutoAuction(AutoAuctionRequest autoAuction) {
        this.autoAuction = autoAuction;
    }
}
