package com.auction.system.repository;

import com.auction.system.domain.ProductImage;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductImageRepository extends JpaRepository<ProductImage, Long> {
    List<ProductImage> findByProductIdOrderByIdAsc(Long productId);

    List<ProductImage> findByProductIdInOrderByIdAsc(Collection<Long> productIds);

    Optional<ProductImage> findByIdAndProductId(Long id, Long productId);

    void deleteByProductId(Long productId);
}
