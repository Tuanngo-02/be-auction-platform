package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

public class SellerStatisticsDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private long totalProducts;
    private long approvedProducts;
    private long totalAuctions;
    private long activeAuctions;
    private long finishedAuctions;
    private long auctionsWithWinner;
    private long totalOrders;
    private long completedOrders;
    private BigDecimal totalOrderValue;
    private BigDecimal paidValue;
    private BigDecimal successRate;
    private List<SellerRevenueByDayDTO> revenueByDay;
    private List<SellerAuctionStatusCountDTO> auctionsByStatus;
    private List<SellerTopProductDTO> topProducts;

    public long getTotalProducts() {
        return totalProducts;
    }

    public void setTotalProducts(long totalProducts) {
        this.totalProducts = totalProducts;
    }

    public long getApprovedProducts() {
        return approvedProducts;
    }

    public void setApprovedProducts(long approvedProducts) {
        this.approvedProducts = approvedProducts;
    }

    public long getTotalAuctions() {
        return totalAuctions;
    }

    public void setTotalAuctions(long totalAuctions) {
        this.totalAuctions = totalAuctions;
    }

    public long getActiveAuctions() {
        return activeAuctions;
    }

    public void setActiveAuctions(long activeAuctions) {
        this.activeAuctions = activeAuctions;
    }

    public long getFinishedAuctions() {
        return finishedAuctions;
    }

    public void setFinishedAuctions(long finishedAuctions) {
        this.finishedAuctions = finishedAuctions;
    }

    public long getAuctionsWithWinner() {
        return auctionsWithWinner;
    }

    public void setAuctionsWithWinner(long auctionsWithWinner) {
        this.auctionsWithWinner = auctionsWithWinner;
    }

    public long getTotalOrders() {
        return totalOrders;
    }

    public void setTotalOrders(long totalOrders) {
        this.totalOrders = totalOrders;
    }

    public long getCompletedOrders() {
        return completedOrders;
    }

    public void setCompletedOrders(long completedOrders) {
        this.completedOrders = completedOrders;
    }

    public BigDecimal getTotalOrderValue() {
        return totalOrderValue;
    }

    public void setTotalOrderValue(BigDecimal totalOrderValue) {
        this.totalOrderValue = totalOrderValue;
    }

    public BigDecimal getPaidValue() {
        return paidValue;
    }

    public void setPaidValue(BigDecimal paidValue) {
        this.paidValue = paidValue;
    }

    public BigDecimal getSuccessRate() {
        return successRate;
    }

    public void setSuccessRate(BigDecimal successRate) {
        this.successRate = successRate;
    }

    public List<SellerRevenueByDayDTO> getRevenueByDay() {
        return revenueByDay;
    }

    public void setRevenueByDay(List<SellerRevenueByDayDTO> revenueByDay) {
        this.revenueByDay = revenueByDay;
    }

    public List<SellerAuctionStatusCountDTO> getAuctionsByStatus() {
        return auctionsByStatus;
    }

    public void setAuctionsByStatus(List<SellerAuctionStatusCountDTO> auctionsByStatus) {
        this.auctionsByStatus = auctionsByStatus;
    }

    public List<SellerTopProductDTO> getTopProducts() {
        return topProducts;
    }

    public void setTopProducts(List<SellerTopProductDTO> topProducts) {
        this.topProducts = topProducts;
    }
}
