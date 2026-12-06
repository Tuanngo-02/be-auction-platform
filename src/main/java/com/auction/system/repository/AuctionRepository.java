package com.auction.system.repository;

import com.auction.system.domain.Auction;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionRepository extends JpaRepository<Auction, Long>, JpaSpecificationExecutor<Auction> {
    boolean existsByProductId(Long productId);

    long countByStatus(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Auction a WHERE a.id = :id")
    Optional<Auction> findByIdForUpdate(@Param("id") Long id);

    Optional<Auction> findTopByProductIdOrderByIdDesc(Long productId);

    List<Auction> findByProductIdIn(Collection<Long> productIds);

    List<Auction> findByStatusAndStartAtLessThanEqual(String status, Instant now);

    List<Auction> findByStatusAndEndAtLessThanEqual(String status, Instant now);

    boolean existsByProductIdAndStatusNotIn(Long productId, Collection<String> statuses);

    boolean existsByProductIdAndIdNotAndStatusNotIn(Long productId, Long id, Collection<String> statuses);

    @Query(
        """
        SELECT a FROM Auction a
        JOIN a.product p
        WHERE p.sellerId = :sellerId
          AND a.startAt >= :from
          AND a.startAt < :to
        """
    )
    List<Auction> findBySellerIdAndStartAtRange(@Param("sellerId") Long sellerId, @Param("from") Instant from, @Param("to") Instant to);

    @Query(
        """
        SELECT a FROM Auction a
        JOIN a.product p
        WHERE p.sellerId = :sellerId
          AND a.endAt >= :from
          AND a.endAt < :to
        """
    )
    List<Auction> findBySellerIdAndEndAtRange(@Param("sellerId") Long sellerId, @Param("from") Instant from, @Param("to") Instant to);
}
