package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class ProductConditionDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String code;
    private String label;

    public ProductConditionDTO() {}

    public ProductConditionDTO(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }
}
