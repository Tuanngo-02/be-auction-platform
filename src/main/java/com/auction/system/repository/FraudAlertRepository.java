package com.auction.system.repository;

import com.auction.system.domain.FraudAlert;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface FraudAlertRepository extends JpaRepository<FraudAlert, Long> {
    List<FraudAlert> findByAuctionIdOrderByCreatedAtDescIdDesc(Long auctionId);

    List<FraudAlert> findByAuctionIdInOrderByCreatedAtDescIdDesc(Collection<Long> auctionIds);
}
