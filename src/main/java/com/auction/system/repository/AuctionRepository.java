package com.auction.system.repository;

import com.auction.system.domain.Auction;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

@Repository
public interface AuctionRepository extends JpaRepository<Auction, Long>, JpaSpecificationExecutor<Auction> {
    boolean existsByProductId(Long productId);

    Optional<Auction> findTopByProductIdOrderByIdDesc(Long productId);

    boolean existsByProductIdAndStatusNotIn(Long productId, Collection<String> statuses);

    boolean existsByProductIdAndIdNotAndStatusNotIn(Long productId, Long id, Collection<String> statuses);
}
