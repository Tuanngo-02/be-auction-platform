package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

public class SellerTopProductDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long productId;
    private String productInformation;
    private BigDecimal winningPrice;

    public SellerTopProductDTO() {}

    public SellerTopProductDTO(Long productId, String productInformation, BigDecimal winningPrice) {
        this.productId = productId;
        this.productInformation = productInformation;
        this.winningPrice = winningPrice;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public String getProductInformation() {
        return productInformation;
    }

    public void setProductInformation(String productInformation) {
        this.productInformation = productInformation;
    }

    public BigDecimal getWinningPrice() {
        return winningPrice;
    }

    public void setWinningPrice(BigDecimal winningPrice) {
        this.winningPrice = winningPrice;
    }
}
