package com.auction.system.repository;

import com.auction.system.domain.Bid;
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
public interface BidRepository extends JpaRepository<Bid, Long> {
    interface AuctionBidStatsProjection {
        Long getAuctionId();
        BigDecimal getMaxBidAmount();
        long getBidCount();
    }

    boolean existsByAuctionId(Long auctionId);

    List<Bid> findAllByAuctionIdOrderByPlacedAtDescIdDesc(Long auctionId);

    List<Bid> findByBidderIdOrderByPlacedAtDescIdDesc(Long bidderId);

    List<Bid> findByAuctionIdAndBidderIdOrderByPlacedAtDescIdDesc(Long auctionId, Long bidderId);

    Optional<Bid> findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(Long auctionId, String validityStatus);

    boolean existsByAuctionIdAndBidderId(Long auctionId, Long bidderId);

    Page<Bid> findByAuctionIdOrderByPlacedAtDescIdDesc(Long auctionId, Pageable pageable);

    long countByAuctionIdAndValidityStatus(Long auctionId, String validityStatus);

    @Query("SELECT COUNT(DISTINCT b.bidderId) FROM Bid b WHERE b.auctionId = :auctionId AND b.validityStatus = :validityStatus")
    long countDistinctBidderIdByAuctionIdAndValidityStatus(
        @Param("auctionId") Long auctionId,
        @Param("validityStatus") String validityStatus
    );

    @Query("SELECT MAX(b.bidAmount) FROM Bid b WHERE b.auctionId = :auctionId AND b.validityStatus = :validityStatus")
    Optional<BigDecimal> findMaxBidAmountByAuctionIdAndValidityStatus(
        @Param("auctionId") Long auctionId,
        @Param("validityStatus") String validityStatus
    );

    @Query(
        """
        SELECT b.auctionId AS auctionId, MAX(b.bidAmount) AS maxBidAmount, COUNT(b.id) AS bidCount
        FROM Bid b
        WHERE b.auctionId IN :auctionIds AND b.validityStatus = :validityStatus
        GROUP BY b.auctionId
        """
    )
    List<AuctionBidStatsProjection> findBidStatsByAuctionIdsAndValidityStatus(
        @Param("auctionIds") Collection<Long> auctionIds,
        @Param("validityStatus") String validityStatus
    );
}
