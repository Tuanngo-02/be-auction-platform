package com.auction.system.repository;

import com.auction.system.domain.Deposit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DepositRepository extends JpaRepository<Deposit, Long> {
    boolean existsByAuctionId(Long auctionId);
}
