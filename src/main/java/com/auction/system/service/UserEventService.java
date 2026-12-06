package com.auction.system.service;

import com.auction.system.config.RecommendationAsyncConfiguration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi nhật ký hành vi vào bảng {@code user_event} (VIEW, WATCH, UNWATCH, JOIN, BID).
 * Chạy {@link Async} trên executor riêng {@code userEventExecutor} (hàng đợi có giới hạn, đầy thì bỏ sự kiện) để không làm chậm
 * request; lỗi khi ghi chỉ được log, không ném ra ngoài.
 * Cần {@link Transactional}: pool Hikari tắt auto-commit nên ghi ngoài transaction sẽ không được commit.
 * Dữ liệu dùng để xuất CSV, hiệu chỉnh trọng số "Phiên hot" hoặc huấn luyện mô hình sau này.
 */
@Service
public class UserEventService {

    public static final String VIEW = "VIEW";
    public static final String WATCH = "WATCH";
    public static final String UNWATCH = "UNWATCH";
    public static final String JOIN = "JOIN";
    public static final String BID = "BID";

    private static final Set<String> TYPES = Set.of(VIEW, WATCH, UNWATCH, JOIN, BID);
    /** Bù lệch đồng hồ giữa JVM và DB khi dò bid vừa đặt. */
    private static final long BID_LOOKBACK_SECONDS = 2;
    private static final Logger LOG = LoggerFactory.getLogger(UserEventService.class);

    private final JdbcTemplate jdbc;

    public UserEventService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Ghi một sự kiện.
     *
     * @param login người thực hiện; null = khách chưa đăng nhập (chỉ chấp nhận với VIEW)
     */
    @Async(RecommendationAsyncConfiguration.USER_EVENT_EXECUTOR)
    @Transactional
    public void record(String login, Long auctionId, String eventType, Instant at) {
        record(login, auctionId, eventType, at, null);
    }

    /**
     * Ghi một sự kiện kèm nguồn ({@code ref}, ví dụ foryou_explore: lượt xem đến từ thẻ khám phá của "Dành cho bạn").
     *
     * @param ref null hoặc tối đa 30 ký tự
     */
    @Async(RecommendationAsyncConfiguration.USER_EVENT_EXECUTOR)
    @Transactional
    public void record(String login, Long auctionId, String eventType, Instant at, String ref) {
        if (auctionId == null || !TYPES.contains(eventType) || (login == null && !VIEW.equals(eventType))) {
            return;
        }
        try {
            jdbc.update(
                "INSERT INTO user_event (user_id, auction_id, event_type, created_at, ref) " +
                    "SELECT (SELECT u.id FROM jhi_user u WHERE u.login = ?), a.id, ?, ?, ? FROM auction a WHERE a.id = ?",
                login,
                eventType,
                db(at),
                ref == null || ref.length() > 30 ? null : ref,
                auctionId
            );
        } catch (DataAccessException e) {
            LOG.warn("Không ghi được user_event {} auction={}: {}", eventType, auctionId, e.getMessage());
        }
    }

    /**
     * Ghi sự kiện BID nếu người dùng vừa có bid hợp lệ trong phiên kể từ {@code since}.
     * (Đặt giá qua WebSocket không trả lỗi bằng exception nên phải dò lại trong bảng bid.)
     */
    @Async(RecommendationAsyncConfiguration.USER_EVENT_EXECUTOR)
    @Transactional
    public void recordBidIfPlaced(String login, Long auctionId, Instant since) {
        if (login == null || auctionId == null) {
            return;
        }
        try {
            jdbc.update(
                "INSERT INTO user_event (user_id, auction_id, event_type, created_at) " +
                    "SELECT b.bidder_id, b.auction_id, 'BID', b.placed_at FROM bid b " +
                    "JOIN jhi_user u ON u.id = b.bidder_id " +
                    "WHERE u.login = ? AND b.auction_id = ? AND b.validity_status = 'VALID' AND b.placed_at >= ? " +
                    "AND NOT EXISTS (SELECT 1 FROM user_event e WHERE e.user_id = b.bidder_id AND e.auction_id = b.auction_id " +
                    "AND e.event_type = 'BID' AND e.created_at = b.placed_at) " +
                    "ORDER BY b.id DESC LIMIT 1",
                login,
                auctionId,
                db(since.minusSeconds(BID_LOOKBACK_SECONDS))
            );
        } catch (DataAccessException e) {
            LOG.warn("Không ghi được user_event BID auction={}: {}", auctionId, e.getMessage());
        }
    }

    private static LocalDateTime db(Instant instant) {
        return LocalDateTime.ofInstant(instant == null ? Instant.now() : instant, ZoneOffset.UTC);
    }
}
