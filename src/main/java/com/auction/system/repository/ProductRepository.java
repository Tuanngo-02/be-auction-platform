package com.auction.system.repository;

import com.auction.system.domain.Product;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {
    List<Product> findBySellerIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(Long sellerId, Instant from, Instant to);
}
