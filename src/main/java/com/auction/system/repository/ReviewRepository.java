package com.auction.system.repository;

import com.auction.system.domain.Review;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ReviewRepository extends JpaRepository<Review, Long> {
    Optional<Review> findByOrderIdAndReviewerId(Long orderId, Long reviewerId);

    boolean existsByOrderIdAndReviewerId(Long orderId, Long reviewerId);
}
