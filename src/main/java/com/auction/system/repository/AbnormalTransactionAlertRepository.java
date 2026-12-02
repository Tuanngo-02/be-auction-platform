package com.auction.system.repository;

import com.auction.system.domain.AbnormalTransactionAlert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AbnormalTransactionAlertRepository extends JpaRepository<AbnormalTransactionAlert, Long> {
    Page<AbnormalTransactionAlert> findByStatusIgnoreCaseOrderByCreatedAtDescIdDesc(String status, Pageable pageable);

    Page<AbnormalTransactionAlert> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
