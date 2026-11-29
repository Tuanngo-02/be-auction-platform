package com.auction.system.repository;

import com.auction.system.domain.Refund;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface RefundRepository extends JpaRepository<Refund, Long> {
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
