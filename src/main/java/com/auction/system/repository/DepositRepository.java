package com.auction.system.repository;

import com.auction.system.domain.Deposit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DepositRepository extends JpaRepository<Deposit, Long> {
    boolean existsByAuctionId(Long auctionId);

    Optional<Deposit> findTopByAuctionIdAndBidderIdOrderByIdDesc(Long auctionId, Long bidderId);

    List<Deposit> findByBidderIdAndAuctionIdIn(Long bidderId, Collection<Long> auctionIds);
}
