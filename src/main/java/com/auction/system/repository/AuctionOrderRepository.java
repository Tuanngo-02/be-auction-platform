package com.auction.system.repository;

import com.auction.system.domain.AuctionOrder;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionOrderRepository extends JpaRepository<AuctionOrder, Long>, JpaSpecificationExecutor<AuctionOrder> {
    boolean existsByAuctionId(Long auctionId);

    /** Các sản phẩm (trong danh sách) đã phát sinh đơn hàng ở bất kỳ phiên nào. */
    @Query("SELECT DISTINCT a.productId FROM AuctionOrder o JOIN o.auction a WHERE a.productId IN :productIds")
    Set<Long> findProductIdsWithOrder(@Param("productIds") Collection<Long> productIds);

    /** Khóa dòng đơn hàng (SELECT … FOR UPDATE) để tuần tự hóa thanh toán / thay đổi trạng thái đơn. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM AuctionOrder o WHERE o.id = :id")
    Optional<AuctionOrder> findByIdForUpdate(@Param("id") Long id);

    Optional<AuctionOrder> findByAuctionId(Long auctionId);

    @Query(
        """
        SELECT o FROM AuctionOrder o
        JOIN o.auction a
        JOIN a.product p
        WHERE p.sellerId = :sellerId
          AND o.createdAt >= :from
          AND o.createdAt < :to
        ORDER BY o.createdAt DESC, o.id DESC
        """
    )
    List<AuctionOrder> findBySellerIdAndCreatedAtRange(
        @Param("sellerId") Long sellerId,
        @Param("from") Instant from,
        @Param("to") Instant to
    );

    @Query(
        """
        SELECT o FROM AuctionOrder o
        JOIN AuctionResult r ON r.auctionId = o.auctionId
        JOIN Bid b ON b.id = r.winningBidId
        WHERE b.bidderId = :bidderId
        ORDER BY o.createdAt DESC, o.id DESC
        """
    )
    List<AuctionOrder> findByWinnerBidderId(@Param("bidderId") Long bidderId);
}
