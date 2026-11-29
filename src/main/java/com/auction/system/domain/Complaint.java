package com.auction.system.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

@Entity
@Table(name = "complaint")
public class Complaint implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @Column(name = "requester_id", nullable = false)
    private Long requesterId;

    @Column(name = "support_admin_id")
    private Long supportAdminId;

    @Column(name = "auction_id")
    private Long auctionId;

    @Column(name = "order_id")
    private Long orderId;

    @NotNull
    @Size(max = 1000)
    @Column(name = "complaint_content", length = 1000, nullable = false)
    private String complaintContent;

    @Column(name = "created_at")
    private Instant createdAt = Instant.now();

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getRequesterId() {
        return requesterId;
    }

    public void setRequesterId(Long requesterId) {
        this.requesterId = requesterId;
    }

    public Long getSupportAdminId() {
        return supportAdminId;
    }

    public void setSupportAdminId(Long supportAdminId) {
        this.supportAdminId = supportAdminId;
    }

    public Long getAuctionId() {
        return auctionId;
    }

    public void setAuctionId(Long auctionId) {
        this.auctionId = auctionId;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public String getComplaintContent() {
        return complaintContent;
    }

    public void setComplaintContent(String complaintContent) {
        this.complaintContent = complaintContent;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Complaint other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return (
            "Complaint{id=" +
            id +
            ", requesterId=" +
            requesterId +
            ", supportAdminId=" +
            supportAdminId +
            ", auctionId=" +
            auctionId +
            ", orderId=" +
            orderId +
            "}"
        );
    }
}
