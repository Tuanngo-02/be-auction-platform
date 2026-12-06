package com.auction.system.repository;

import com.auction.system.domain.AuctionResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionResultRepository extends JpaRepository<AuctionResult, Long> {}
