package com.auction.system.repository;

import com.auction.system.domain.ProductModeration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductModerationRepository extends JpaRepository<ProductModeration, Long> {
    Optional<ProductModeration> findTopByProductIdOrderByCreatedAtDescIdDesc(Long productId);

    List<ProductModeration> findByProductIdOrderByCreatedAtDescIdDesc(Long productId);

    void deleteByProductId(Long productId);
}
