package com.auction.system.repository;

import com.auction.system.domain.Refund;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface RefundRepository extends JpaRepository<Refund, Long> {
    /** Khóa dòng yêu cầu hoàn tiền (SELECT … FOR UPDATE) trước khi xử lý. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Refund r WHERE r.id = :id")
    Optional<Refund> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM Refund r WHERE r.paymentId = :paymentId AND r.status = :status")
    BigDecimal sumAmountByPaymentIdAndStatus(@Param("paymentId") Long paymentId, @Param("status") String status);

    @Query(
        value = """
        SELECT r FROM Refund r
        WHERE r.paymentId IN (
            SELECT p.id FROM Payment p
            WHERE p.orderId IN (
                SELECT o.id FROM AuctionOrder o
                JOIN o.auction a
                JOIN a.product prod
                WHERE prod.sellerId = :userId
                   OR o.auctionId IN (
                       SELECT ar.auctionId FROM AuctionResult ar
                       JOIN Bid b ON ar.winningBidId = b.id
                       WHERE b.bidderId = :userId
                   )
            )
        )
        ORDER BY r.createdAt DESC, r.id DESC
        """,
        countQuery = """
        SELECT COUNT(r) FROM Refund r
        WHERE r.paymentId IN (
            SELECT p.id FROM Payment p
            WHERE p.orderId IN (
                SELECT o.id FROM AuctionOrder o
                JOIN o.auction a
                JOIN a.product prod
                WHERE prod.sellerId = :userId
                   OR o.auctionId IN (
                       SELECT ar.auctionId FROM AuctionResult ar
                       JOIN Bid b ON ar.winningBidId = b.id
                       WHERE b.bidderId = :userId
                   )
            )
        )
        """
    )
    Page<Refund> findByParticipantUserId(@Param("userId") Long userId, Pageable pageable);
}
