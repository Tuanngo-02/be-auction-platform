package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class SellerOrderBuyerDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String alias;

    public SellerOrderBuyerDTO() {}

    public SellerOrderBuyerDTO(String alias) {
        this.alias = alias;
    }

    public String getAlias() {
        return alias;
    }

    public void setAlias(String alias) {
        this.alias = alias;
    }
}
