package com.auction.system.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Truy vấn phục vụ "Dành cho bạn": lịch sử hành vi (user_event) và các phiên không nên gợi ý lại. */
@Repository
public class PersonalRecommendationRepository {

    /** Một dòng user_event của người dùng. */
    public record UserEventRow(Long auctionId, String eventType, Instant createdAt) {}

    private final JdbcTemplate jdbc;

    public PersonalRecommendationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Tối đa {@code cap} sự kiện gần nhất, trả về theo thứ tự thời gian tăng dần (cũ → mới). */
    public List<UserEventRow> findRecentEvents(Long userId, int cap) {
        List<UserEventRow> rows = jdbc.query(
            "SELECT auction_id, event_type, created_at FROM user_event WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT ?",
            (rs, i) -> {
                Timestamp ts = rs.getTimestamp("created_at");
                // Cột lưu giờ UTC dạng wall-clock (hibernate.jdbc.time_zone = UTC).
                Instant at = ts == null ? Instant.EPOCH : ts.toLocalDateTime().toInstant(ZoneOffset.UTC);
                return new UserEventRow(rs.getLong("auction_id"), rs.getString("event_type"), at);
            },
            userId,
            cap
        );
        return rows.reversed();
    }

    /** Phiên người dùng đã bid, đăng ký / đặt cọc, đang theo dõi, hoặc của chính họ (người bán). */
    public Set<Long> findExcludedAuctionIds(Long userId) {
        return new HashSet<>(
            jdbc.queryForList(
                "SELECT auction_id FROM bid WHERE bidder_id = ? " +
                    "UNION SELECT auction_id FROM auction_participation WHERE bidder_id = ? AND eligibility_status <> 'CANCELLED' " +
                    "UNION SELECT auction_id FROM deposit WHERE bidder_id = ? " +
                    "UNION SELECT auction_id FROM watchlist WHERE user_id = ? " +
                    "UNION SELECT a.id FROM auction a JOIN product p ON p.id = a.product_id WHERE p.seller_id = ?",
                Long.class,
                userId,
                userId,
                userId,
                userId,
                userId
            )
        );
    }
}
