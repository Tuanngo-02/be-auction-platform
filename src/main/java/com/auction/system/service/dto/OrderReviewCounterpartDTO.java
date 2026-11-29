package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class OrderReviewCounterpartDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String role;
    private String alias;

    public OrderReviewCounterpartDTO() {}

    public OrderReviewCounterpartDTO(String role, String alias) {
        this.role = role;
        this.alias = alias;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getAlias() {
        return alias;
    }

    public void setAlias(String alias) {
        this.alias = alias;
    }
}
