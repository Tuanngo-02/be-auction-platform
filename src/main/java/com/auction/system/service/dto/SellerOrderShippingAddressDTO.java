package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class SellerOrderShippingAddressDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String addressText;

    public SellerOrderShippingAddressDTO() {}

    public SellerOrderShippingAddressDTO(String addressText) {
        this.addressText = addressText;
    }

    public String getAddressText() {
        return addressText;
    }

    public void setAddressText(String addressText) {
        this.addressText = addressText;
    }
}
