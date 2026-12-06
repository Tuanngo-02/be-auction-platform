package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

public class SellerRevenueByDayDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String date;
    private BigDecimal orderValue;
    private long orderCount;

    public SellerRevenueByDayDTO() {}

    public SellerRevenueByDayDTO(String date, BigDecimal orderValue, long orderCount) {
        this.date = date;
        this.orderValue = orderValue;
        this.orderCount = orderCount;
    }

    public String getDate() {
        return date;
    }

    public void setDate(String date) {
        this.date = date;
    }

    public BigDecimal getOrderValue() {
        return orderValue;
    }

    public void setOrderValue(BigDecimal orderValue) {
        this.orderValue = orderValue;
    }

    public long getOrderCount() {
        return orderCount;
    }

    public void setOrderCount(long orderCount) {
        this.orderCount = orderCount;
    }
}
