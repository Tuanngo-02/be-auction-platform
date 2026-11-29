package com.auction.system.repository;

import com.auction.system.domain.Auction;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionRepository extends JpaRepository<Auction, Long> {
    boolean existsByProductId(Long productId);

    Optional<Auction> findTopByProductIdOrderByIdDesc(Long productId);
}
