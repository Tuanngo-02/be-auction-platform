package com.auction.system.repository;

import com.auction.system.domain.Shipment;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ShipmentRepository extends JpaRepository<Shipment, Long> {
    Optional<Shipment> findTopByOrderIdOrderByUpdatedAtDescIdDesc(Long orderId);
}
