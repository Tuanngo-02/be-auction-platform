package com.auction.system.repository;

import com.auction.system.domain.WalletTransaction;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface WalletTransactionRepository extends JpaRepository<WalletTransaction, Long>, JpaSpecificationExecutor<WalletTransaction> {
    List<WalletTransaction> findTop5ByWalletIdOrderByCreatedAtDescIdDesc(Long walletId);

    Optional<WalletTransaction> findByReferenceCode(String referenceCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM WalletTransaction t WHERE t.referenceCode = :ref")
    Optional<WalletTransaction> findByReferenceCodeForUpdate(@Param("ref") String referenceCode);

    List<WalletTransaction> findByDepositIdInOrderByCreatedAtAscIdAsc(Collection<Long> depositIds);

    List<WalletTransaction> findByWithdrawalRequestIdOrderByCreatedAtAscIdAsc(Long withdrawalRequestId);
}
