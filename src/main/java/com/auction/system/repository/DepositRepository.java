package com.auction.system.repository;

import com.auction.system.domain.Deposit;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DepositRepository extends JpaRepository<Deposit, Long> {
    boolean existsByAuctionId(Long auctionId);

    boolean existsByAuctionIdAndBidderIdAndStatus(Long auctionId, Long bidderId, String status);

    Optional<Deposit> findTopByAuctionIdAndBidderIdOrderByIdDesc(Long auctionId, Long bidderId);

    List<Deposit> findByBidderIdAndAuctionIdIn(Long bidderId, Collection<Long> auctionIds);

    Page<Deposit> findByBidderIdOrderByIdDesc(Long bidderId, Pageable pageable);

    Page<Deposit> findByBidderIdAndStatusInOrderByIdDesc(Long bidderId, Collection<String> statuses, Pageable pageable);

    List<Deposit> findTop5ByBidderIdAndStatusOrderByIdDesc(Long bidderId, String status);

    long countByBidderIdAndStatusIn(Long bidderId, Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(d.amount), 0) FROM Deposit d WHERE d.bidderId = :bidderId AND d.status IN :statuses")
    BigDecimal sumAmountByBidderIdAndStatusIn(@Param("bidderId") Long bidderId, @Param("statuses") Collection<String> statuses);

    /**
     * Chuyển cọc LOCKED → RELEASED có điều kiện (nguyên tử). Trả về số dòng cập nhật: 1 = được quyền hoàn tiền,
     * 0 = khoản cọc đã được xử lý bởi luồng khác.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Deposit d SET d.status = 'RELEASED' WHERE d.id = :id AND d.status = 'LOCKED'")
    int markReleasedIfLocked(@Param("id") Long id);

    @Query("SELECT d FROM Deposit d WHERE d.status = 'LOCKED' AND d.auctionId IN (SELECT a.id FROM Auction a WHERE a.status IN :statuses)")
    List<Deposit> findLockedByAuctionStatusIn(@Param("statuses") Collection<String> statuses);
}
