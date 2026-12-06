package com.auction.system.repository;

import com.auction.system.domain.LoginSession;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface LoginSessionRepository extends JpaRepository<LoginSession, Long> {
    List<LoginSession> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<LoginSession> findByRefreshToken(String refreshToken);

    Optional<LoginSession> findByIdAndUserId(Long id, Long userId);

    /** Xóa mọi phiên đăng nhập (refresh token) của người dùng — dùng khi đổi/đặt lại mật khẩu hoặc khóa tài khoản. */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("DELETE FROM LoginSession s WHERE s.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
