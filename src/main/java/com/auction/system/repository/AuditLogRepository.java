package com.auction.system.repository;

import com.auction.system.domain.AuditLog;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findByActionStartingWithOrderByActionTimeDescIdDesc(String actionPrefix);
}
