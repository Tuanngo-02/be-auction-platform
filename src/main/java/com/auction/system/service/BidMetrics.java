package com.auction.system.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Đo các lượt đặt giá qua WebSocket (không có trong http.server.requests): số lượt và thời gian xử lý theo kết quả.
 * Thời gian tính từ lúc nhận lệnh tới khi giao dịch commit xong, gồm cả lúc chờ khóa của phiên đấu giá.
 */
@Component
public class BidMetrics {

    public static final String METER_NAME = "auction.bids";
    public static final String RESULT_TAG = "result";
    public static final String ACCEPTED = "ACCEPTED";
    /** Lỗi ngoài dự kiến (exception), khác với lượt bị từ chối do không hợp lệ. */
    public static final String ERROR = "ERROR";

    /** Đăng ký sẵn ở mức 0 để Prometheus thấy được cả lượt đầu tiên của mỗi kết quả. */
    private static final List<String> KNOWN_RESULTS = List.of(
        ACCEPTED,
        ERROR,
        "USER_NOT_FOUND",
        "LOCK_TIMEOUT",
        "INTERRUPTED",
        "AUCTION_NOT_ACTIVE",
        "SELLER_CANNOT_BID",
        "DEPOSIT_REQUIRED",
        "INVALID_BID_AMOUNT",
        "INSUFFICIENT_BALANCE"
    );

    private final MeterRegistry registry;

    public BidMetrics(MeterRegistry registry) {
        this.registry = registry;
        KNOWN_RESULTS.forEach(this::timer);
    }

    public void record(String result, Duration duration) {
        timer(result).record(duration);
    }

    private Timer timer(String result) {
        return Timer.builder(METER_NAME).description("Realtime bids by result").tag(RESULT_TAG, result).register(registry);
    }
}
