package com.auction.system.service;

import java.time.Duration;
import java.time.Instant;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Thu hồi access token (JWT) đã cấp cho một người dùng.
 * <p>
 * Khi đổi/đặt lại mật khẩu hoặc khóa tài khoản, lưu mốc thời gian (epoch giây) vào Redis với key
 * {@code auth:pwchanged:{userId}}. JwtDecoder sẽ từ chối mọi token có {@code iat} nhỏ hơn mốc này. Key tự hết hạn sau
 * thời gian sống dài nhất của token, vì khi đó mọi token cũ đều đã hết hạn.
 * <p>
 * Lỗi Redis không được làm hỏng luồng chính: ghi mốc thất bại chỉ log WARN, còn kiểm tra thất bại thì cho qua (fail-open).
 */
@Service
public class TokenRevocationService {

    private static final Logger LOG = LoggerFactory.getLogger(TokenRevocationService.class);
    private static final String KEY_PREFIX = "auth:pwchanged:";

    private final RedissonClient redissonClient;
    private final Duration keyTtl;

    public TokenRevocationService(
        RedissonClient redissonClient,
        @Value("${jhipster.security.authentication.jwt.token-validity-in-seconds:86400}") long tokenValidityInSeconds,
        @Value("${jhipster.security.authentication.jwt.token-validity-in-seconds-for-remember-me:0}") long rememberMeValidityInSeconds
    ) {
        this.redissonClient = redissonClient;
        // Giữ key ít nhất bằng thời gian sống dài nhất của token (kể cả token remember-me cũ) + 1 phút dự phòng
        this.keyTtl = Duration.ofSeconds(Math.max(tokenValidityInSeconds, rememberMeValidityInSeconds) + 60);
    }

    /** Vô hiệu hóa mọi access token của người dùng được cấp trước thời điểm hiện tại. */
    public void revokeAllTokens(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            RAtomicLong value = redissonClient.getAtomicLong(key(userId));
            value.set(Instant.now().getEpochSecond());
            value.expire(keyTtl);
        } catch (Exception e) {
            LOG.warn("Không ghi được mốc thu hồi token cho user {}: {}", userId, e.getMessage());
        }
    }

    /** {@code true} nếu token cấp lúc {@code issuedAt} đã bị thu hồi. Lỗi Redis → coi như chưa thu hồi (fail-open). */
    public boolean isRevoked(Long userId, Instant issuedAt) {
        if (userId == null || issuedAt == null) {
            return false;
        }
        try {
            long revokedAt = redissonClient.getAtomicLong(key(userId)).get();
            return revokedAt > 0 && issuedAt.getEpochSecond() < revokedAt;
        } catch (Exception e) {
            LOG.warn("Không kiểm tra được mốc thu hồi token cho user {}: {}", userId, e.getMessage());
            return false;
        }
    }

    private static String key(Long userId) {
        return KEY_PREFIX + userId;
    }
}
