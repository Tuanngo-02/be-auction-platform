package com.auction.system.repository;

import com.auction.system.domain.Payment;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
    List<Payment> findByOrderIdOrderByCreatedAtDescIdDesc(Long orderId);

    List<Payment> findByOrderIdInOrderByCreatedAtDescIdDesc(Collection<Long> orderIds);
}
