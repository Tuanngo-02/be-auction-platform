package com.auction.system.service.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public class ConfirmDepositRequestDTO {

    @NotNull(message = "Số tiền cọc không được để trống")
    @DecimalMin(value = "0.01", message = "Số tiền cọc phải lớn hơn 0")
    private BigDecimal amount;

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }
}
