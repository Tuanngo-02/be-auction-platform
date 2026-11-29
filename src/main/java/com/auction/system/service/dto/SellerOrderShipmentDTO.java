package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class SellerOrderShipmentDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long shipmentId;
    private String deliveryStatus;
    private Instant updatedAt;

    public SellerOrderShipmentDTO() {}

    public SellerOrderShipmentDTO(Long shipmentId, String deliveryStatus, Instant updatedAt) {
        this.shipmentId = shipmentId;
        this.deliveryStatus = deliveryStatus;
        this.updatedAt = updatedAt;
    }

    public Long getShipmentId() {
        return shipmentId;
    }

    public void setShipmentId(Long shipmentId) {
        this.shipmentId = shipmentId;
    }

    public String getDeliveryStatus() {
        return deliveryStatus;
    }

    public void setDeliveryStatus(String deliveryStatus) {
        this.deliveryStatus = deliveryStatus;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
