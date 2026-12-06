package com.auction.system.service;

import java.time.Duration;
import java.util.Locale;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * Chống dò mã OTP 6 số: giới hạn số lần nhập sai cho mỗi mã và số lần yêu cầu gửi mã cho mỗi email.
 * Bộ đếm nằm trên Redis nên không bị rollback khi giao dịch DB ném lỗi "OTP sai".
 */
@Component
public class OtpAttemptGuard {

    /** Số lần nhập sai tối đa cho một mã OTP; quá số này mã bị khóa, phải yêu cầu mã mới. */
    static final int MAX_FAILED_ATTEMPTS = 5;
    /** Số lần gửi mã tối đa cho một email + mục đích trong {@link #SEND_WINDOW}. */
    static final int MAX_SENDS_PER_WINDOW = 5;

    private static final Duration FAIL_COUNTER_TTL = Duration.ofMinutes(10);
    private static final Duration SEND_WINDOW = Duration.ofMinutes(15);
    private static final String ENTITY_NAME = "otp";

    private final RedissonClient redissonClient;

    public OtpAttemptGuard(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    /** Gọi trước khi tạo và gửi mã mới; ném lỗi nếu email đã yêu cầu quá nhiều lần trong cửa sổ thời gian. */
    public void checkSendAllowed(String email, String purpose) {
        RAtomicLong counter = redissonClient.getAtomicLong(sendKey(email, purpose));
        long sends = counter.incrementAndGet();
        if (sends == 1) {
            counter.expire(SEND_WINDOW);
        }
        if (sends > MAX_SENDS_PER_WINDOW) {
            throw new BadRequestServiceException(
                "Bạn đã yêu cầu quá nhiều mã OTP, vui lòng thử lại sau 15 phút",
                ENTITY_NAME,
                "otptoomanyrequests"
            );
        }
    }

    /** Ném lỗi nếu mã OTP này đã bị nhập sai quá số lần cho phép. */
    public void assertNotLocked(Long otpId) {
        if (redissonClient.getAtomicLong(failKey(otpId)).get() >= MAX_FAILED_ATTEMPTS) {
            throw lockedException();
        }
    }

    /** Ghi nhận một lần nhập sai; ném lỗi "đã khóa" nếu vừa chạm ngưỡng, ngược lại ném lỗi OTP sai thông thường. */
    public BadRequestServiceException recordFailure(Long otpId) {
        RAtomicLong counter = redissonClient.getAtomicLong(failKey(otpId));
        long failures = counter.incrementAndGet();
        if (failures == 1) {
            counter.expire(FAIL_COUNTER_TTL);
        }
        if (failures >= MAX_FAILED_ATTEMPTS) {
            return lockedException();
        }
        return new BadRequestServiceException("Mã OTP không đúng hoặc đã hết hạn", ENTITY_NAME, "otpinvalid");
    }

    private BadRequestServiceException lockedException() {
        return new BadRequestServiceException(
            "Mã OTP đã bị khóa do nhập sai quá nhiều lần, vui lòng yêu cầu mã mới",
            ENTITY_NAME,
            "otplocked"
        );
    }

    private static String failKey(Long otpId) {
        return "otp:fail:" + otpId;
    }

    private static String sendKey(String email, String purpose) {
        return "otp:send:" + purpose + ":" + email.trim().toLowerCase(Locale.ROOT);
    }
}
