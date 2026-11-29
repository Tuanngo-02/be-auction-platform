package com.auction.system.repository;

import com.auction.system.domain.AuctionOrder;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionOrderRepository extends JpaRepository<AuctionOrder, Long> {
    boolean existsByAuctionId(Long auctionId);

    Optional<AuctionOrder> findByAuctionId(Long auctionId);
}
