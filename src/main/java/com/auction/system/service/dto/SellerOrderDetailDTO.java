package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class SellerOrderDetailDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long orderId;
    private Long auctionId;
    private String orderStatus;
    private String paymentStatus;
    private Instant createdAt;
    private BigDecimal winningPrice;
    private SellerOrderProductDTO product;
    private SellerOrderBuyerDTO buyer;
    private SellerOrderShippingAddressDTO shippingAddress;
    private List<SellerOrderPaymentDTO> payments;
    private SellerOrderShipmentDTO shipment;
    private List<SellerOrderTimelineItemDTO> timeline;

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public String getOrderStatus() {
        return orderStatus;
    }

    public void setOrderStatus(String orderStatus) {
        this.orderStatus = orderStatus;
    }

    public String getPaymentStatus() {
        return paymentStatus;
    }

    public void setPaymentStatus(String paymentStatus) {
        this.paymentStatus = paymentStatus;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public BigDecimal getWinningPrice() {
        return winningPrice;
    }

    public void setWinningPrice(BigDecimal winningPrice) {
        this.winningPrice = winningPrice;
    }

    public SellerOrderProductDTO getProduct() {
        return product;
    }

    public void setProduct(SellerOrderProductDTO product) {
        this.product = product;
    }

    public SellerOrderBuyerDTO getBuyer() {
        return buyer;
    }

    public void setBuyer(SellerOrderBuyerDTO buyer) {
        this.buyer = buyer;
    }

    public SellerOrderShippingAddressDTO getShippingAddress() {
        return shippingAddress;
    }

    public void setShippingAddress(SellerOrderShippingAddressDTO shippingAddress) {
        this.shippingAddress = shippingAddress;
    }

    public List<SellerOrderPaymentDTO> getPayments() {
        return payments;
    }

    public void setPayments(List<SellerOrderPaymentDTO> payments) {
        this.payments = payments;
    }

    public SellerOrderShipmentDTO getShipment() {
        return shipment;
    }

    public void setShipment(SellerOrderShipmentDTO shipment) {
        this.shipment = shipment;
    }

    public List<SellerOrderTimelineItemDTO> getTimeline() {
        return timeline;
    }

    public void setTimeline(List<SellerOrderTimelineItemDTO> timeline) {
        this.timeline = timeline;
    }
}
