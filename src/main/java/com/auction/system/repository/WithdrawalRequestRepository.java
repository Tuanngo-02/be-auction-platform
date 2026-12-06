package com.auction.system.repository;

import com.auction.system.domain.WithdrawalRequest;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface WithdrawalRequestRepository extends JpaRepository<WithdrawalRequest, Long> {
    /** Khóa dòng yêu cầu rút (SELECT … FOR UPDATE) trước khi duyệt / từ chối / hủy. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM WithdrawalRequest w WHERE w.id = :id")
    Optional<WithdrawalRequest> findByIdForUpdate(@Param("id") Long id);

    Page<WithdrawalRequest> findByWalletIdOrderByCreatedAtDescIdDesc(Long walletId, Pageable pageable);

    @Query("SELECT COALESCE(SUM(w.amount), 0) FROM WithdrawalRequest w WHERE w.walletId = :walletId AND w.status = :status")
    BigDecimal sumAmountByWalletIdAndStatus(@Param("walletId") Long walletId, @Param("status") String status);
}
