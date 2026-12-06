package com.auction.system.repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Đồng xuất hiện giữa các phiên cho "Người xem phiên này cũng quan tâm" (CF item-based).
 *
 * <pre>
 * Hành động "đã quan tâm": VIEW, WATCH, JOIN, BID của người đã đăng nhập (không tính UNWATCH, không tính khách).
 * Mỗi (người, phiên) lấy lần tương tác đầu tiên trong lookback_days ngày gần nhất; mỗi người tối đa max_items_per_user phiên gần nhất.
 * C(A, B)   = số người đã quan tâm cả A và B, hai lần cách nhau ≤ window_hours
 * n(A)      = số người đã quan tâm A
 * sim(A, B) = C(A, B) / (n(A) + n(B) − C(A, B))      (Jaccard)
 * Chỉ trả cặp có n(A) ≥ min_interactions; cả A và B đều đang ACTIVE.
 * </pre>
 *
 * Mỗi (người, phiên) chỉ còn một dòng nên {@code COUNT(*)} trong {@code pairs} chính là số người khác nhau.
 */
@Repository
public class CoOccurrenceRepository {

    /** Một cặp (A = auctionId, B = otherAuctionId). */
    public record CoOccurrence(Long auctionId, Long otherAuctionId, long coUsers, long interestedUsers, double sim) {}

    private static final String SQL = """
    WITH ev AS (
        SELECT ue.user_id, ue.auction_id, MIN(ue.created_at) AS t
        FROM user_event ue
        JOIN auction a ON a.id = ue.auction_id AND a.status = 'ACTIVE'
        WHERE ue.user_id IS NOT NULL
          AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
          AND ue.created_at >= :since
        GROUP BY ue.user_id, ue.auction_id
    ),
    capped AS (
        SELECT user_id, auction_id, t FROM (
            SELECT ev.*, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY t DESC, auction_id DESC) AS rn FROM ev
        ) x
        WHERE rn <= :maxItemsPerUser
    ),
    n AS (
        SELECT auction_id, COUNT(*) AS n_users FROM capped GROUP BY auction_id
    ),
    pairs AS (
        SELECT a.auction_id AS i, b.auction_id AS j, COUNT(*) AS c
        FROM capped a
        JOIN capped b
          ON a.user_id = b.user_id
         AND a.auction_id <> b.auction_id
         AND ABS(EXTRACT(EPOCH FROM (a.t - b.t))) <= :windowSeconds
        GROUP BY a.auction_id, b.auction_id
    )
    SELECT p.i, p.j, p.c, ni.n_users AS n_i,
           p.c::float / (ni.n_users + nj.n_users - p.c) AS sim
    FROM pairs p
    JOIN n ni ON ni.auction_id = p.i
    JOIN n nj ON nj.auction_id = p.j
    WHERE ni.n_users >= :minInteractions
    ORDER BY p.i, sim DESC, p.c DESC, p.j
    """;

    /**
     * Bản tính cho MỘT phiên A (đọc khi cache trống), cho kết quả giống hệt {@link #SQL} lọc theo A nhưng chỉ quét người liên quan:
     * <ul>
     *   <li>{@code capped} của một người chỉ phụ thuộc hành vi của chính người đó, nên tính trên tập con người dùng vẫn ra đúng các dòng đó.</li>
     *   <li>Người có A trong {@code capped} chắc chắn có sự kiện trên A → đủ để tính n(A) và C(A, B) ({@code ua}).</li>
     *   <li>Người có B trong {@code capped} chắc chắn có sự kiện trên B → đủ để tính n(B) cho các B ứng viên ({@code ub}).</li>
     * </ul>
     * Cùng Jaccard, cùng giới hạn max_items_per_user / window_hours / min_interactions với job nền.
     */
    private static final String SQL_ONE = """
    WITH ua AS (
        SELECT DISTINCT ue.user_id
        FROM user_event ue
        WHERE ue.auction_id = :auctionId
          AND ue.user_id IS NOT NULL
          AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
          AND ue.created_at >= :since
    ),
    ev_a AS (
        SELECT ue.user_id, ue.auction_id, MIN(ue.created_at) AS t
        FROM user_event ue
        JOIN auction a ON a.id = ue.auction_id AND a.status = 'ACTIVE'
        WHERE ue.user_id IN (SELECT user_id FROM ua)
          AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
          AND ue.created_at >= :since
        GROUP BY ue.user_id, ue.auction_id
    ),
    capped_a AS (
        SELECT user_id, auction_id, t FROM (
            SELECT ev_a.*, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY t DESC, auction_id DESC) AS rn FROM ev_a
        ) x
        WHERE rn <= :maxItemsPerUser
    ),
    a_rows AS (
        SELECT user_id, auction_id, t FROM capped_a WHERE auction_id = :auctionId
    ),
    ni AS (
        SELECT COUNT(*) AS n_users FROM a_rows
    ),
    pairs AS (
        SELECT a.auction_id AS i, b.auction_id AS j, COUNT(*) AS c
        FROM a_rows a
        JOIN capped_a b
          ON a.user_id = b.user_id
         AND a.auction_id <> b.auction_id
         AND ABS(EXTRACT(EPOCH FROM (a.t - b.t))) <= :windowSeconds
        GROUP BY a.auction_id, b.auction_id
    ),
    ub AS (
        SELECT DISTINCT ue.user_id
        FROM user_event ue
        WHERE ue.auction_id IN (SELECT j FROM pairs)
          AND ue.user_id IS NOT NULL
          AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
          AND ue.created_at >= :since
    ),
    ev_b AS (
        SELECT ue.user_id, ue.auction_id, MIN(ue.created_at) AS t
        FROM user_event ue
        JOIN auction a ON a.id = ue.auction_id AND a.status = 'ACTIVE'
        WHERE ue.user_id IN (SELECT user_id FROM ub)
          AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
          AND ue.created_at >= :since
        GROUP BY ue.user_id, ue.auction_id
    ),
    capped_b AS (
        SELECT user_id, auction_id FROM (
            SELECT ev_b.*, ROW_NUMBER() OVER (PARTITION BY user_id ORDER BY t DESC, auction_id DESC) AS rn FROM ev_b
        ) x
        WHERE rn <= :maxItemsPerUser
    ),
    nj AS (
        SELECT auction_id, COUNT(*) AS n_users FROM capped_b
        WHERE auction_id IN (SELECT j FROM pairs)
        GROUP BY auction_id
    )
    SELECT p.i, p.j, p.c, ni.n_users AS n_i,
           p.c::float / (ni.n_users + nj.n_users - p.c) AS sim
    FROM pairs p
    CROSS JOIN ni
    JOIN nj ON nj.auction_id = p.j
    WHERE ni.n_users >= :minInteractions
    ORDER BY p.i, sim DESC, p.c DESC, p.j
    """;

    private static final String SQL_INTERESTED_USERS = """
    SELECT COUNT(DISTINCT ue.user_id)
    FROM user_event ue
    WHERE ue.auction_id = :auctionId
      AND ue.user_id IS NOT NULL
      AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
      AND ue.created_at >= :since
    """;

    private final NamedParameterJdbcTemplate jdbc;

    public CoOccurrenceRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param auctionId null = tính cho mọi phiên (job nền); khác null = chỉ các cặp có A = auctionId, dùng {@link #SQL_ONE}
     *     (lọc người dùng từ đầu thay vì quét toàn bộ user_event)
     * @param since chỉ xét hành vi từ thời điểm này (UTC)
     */
    public List<CoOccurrence> findCoOccurrences(
        Long auctionId,
        Instant since,
        long windowSeconds,
        int minInteractions,
        int maxItemsPerUser
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
            .addValue("auctionId", auctionId)
            .addValue("since", toDbTime(since))
            .addValue("windowSeconds", windowSeconds)
            .addValue("minInteractions", minInteractions)
            .addValue("maxItemsPerUser", maxItemsPerUser);
        return jdbc.query(auctionId == null ? SQL : SQL_ONE, params, (rs, rowNum) ->
            new CoOccurrence(rs.getLong("i"), rs.getLong("j"), rs.getLong("c"), rs.getLong("n_i"), rs.getDouble("sim"))
        );
    }

    /** Số người đã đăng nhập khác nhau đã quan tâm một phiên (dùng khi phiên chưa có cặp nào). */
    public long countInterestedUsers(Long auctionId, Instant since) {
        Long count = jdbc.queryForObject(
            SQL_INTERESTED_USERS,
            new MapSqlParameterSource().addValue("auctionId", auctionId).addValue("since", toDbTime(since)),
            Long.class
        );
        return count == null ? 0 : count;
    }

    /** Cột {@code created_at} lưu giờ UTC dạng wall-clock (hibernate.jdbc.time_zone = UTC). */
    private static LocalDateTime toDbTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
