package com.auction.system.repository;

import com.auction.system.domain.AuctionParticipation;
import com.auction.system.domain.AuctionParticipationId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionParticipationRepository extends JpaRepository<AuctionParticipation, AuctionParticipationId> {
    boolean existsByAuctionId(Long auctionId);

    boolean existsByAuctionIdAndBidderId(Long auctionId, Long bidderId);
}
