package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class ProductConditionDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String code;
    private String label;
    private String description;

    public ProductConditionDTO() {}

    public ProductConditionDTO(String code, String label, String description) {
        this(code, label);
        this.description = description;
    }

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

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }
}
