package com.auction.system.repository;

import com.auction.system.domain.AuctionModeration;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionModerationRepository extends JpaRepository<AuctionModeration, Long> {
    Optional<AuctionModeration> findTopByAuctionIdOrderByCreatedAtDescIdDesc(Long auctionId);

    void deleteByAuctionId(Long auctionId);
}
