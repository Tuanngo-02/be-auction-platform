package com.auction.system.repository;

import com.auction.system.domain.Deposit;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DepositRepository extends JpaRepository<Deposit, Long> {
    boolean existsByAuctionId(Long auctionId);

    Optional<Deposit> findTopByAuctionIdAndBidderIdOrderByIdDesc(Long auctionId, Long bidderId);

    List<Deposit> findByBidderIdAndAuctionIdIn(Long bidderId, Collection<Long> auctionIds);

    Page<Deposit> findByBidderIdOrderByIdDesc(Long bidderId, Pageable pageable);

    Page<Deposit> findByBidderIdAndStatusInOrderByIdDesc(Long bidderId, Collection<String> statuses, Pageable pageable);

    List<Deposit> findTop5ByBidderIdAndStatusOrderByIdDesc(Long bidderId, String status);

    long countByBidderIdAndStatusIn(Long bidderId, Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(d.amount), 0) FROM Deposit d WHERE d.bidderId = :bidderId AND d.status IN :statuses")
    BigDecimal sumAmountByBidderIdAndStatusIn(@Param("bidderId") Long bidderId, @Param("statuses") Collection<String> statuses);

    @Query("SELECT d FROM Deposit d WHERE d.status = 'LOCKED' AND d.auctionId IN (SELECT a.id FROM Auction a WHERE a.status IN :statuses)")
    List<Deposit> findLockedByAuctionStatusIn(@Param("statuses") Collection<String> statuses);
}
