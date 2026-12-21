package com.auction.system.repository;

import com.auction.system.domain.Product;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {
    List<Product> findBySellerIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(Long sellerId, Instant from, Instant to);

    /** Khóa dòng sản phẩm (SELECT ... FOR UPDATE) để tuần tự hóa sửa sản phẩm / xét duyệt đồng thời. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id = :id")
    Optional<Product> findByIdForUpdate(@Param("id") Long id);

    boolean existsByCategoryId(Long categoryId);

    long countByCategoryId(Long categoryId);

    /** Số sản phẩm theo danh mục: mỗi dòng là {@code [categoryId, count]}. */
    @Query("SELECT p.categoryId, COUNT(p) FROM Product p WHERE p.categoryId IS NOT NULL GROUP BY p.categoryId")
    List<Object[]> countGroupByCategory();
}
