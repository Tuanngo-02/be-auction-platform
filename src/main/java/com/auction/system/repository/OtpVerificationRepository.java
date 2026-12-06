package com.auction.system.repository;

import com.auction.system.domain.OtpVerification;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface OtpVerificationRepository extends JpaRepository<OtpVerification, Long> {
    Optional<OtpVerification> findTopByEmailIgnoreCaseAndOtpTypeAndUsedFalseOrderByCreatedAtDesc(String email, String otpType);

    Optional<OtpVerification> findByResetTokenAndUsedFalse(String resetToken);

    /** Đánh dấu OTP đã dùng có điều kiện (nguyên tử). Trả về 1 nếu lần gọi này tiêu thụ được OTP, 0 nếu đã bị dùng. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE OtpVerification o SET o.used = true WHERE o.id = :id AND o.used = false")
    int markUsedIfUnused(@Param("id") Long id);
}
