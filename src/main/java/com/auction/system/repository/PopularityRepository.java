package com.auction.system.repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Tính điểm "Phiên hot" bằng native SQL (PostgreSQL window function):
 *
 * <pre>
 * hot_score = hạng%(số_bid + w_bidder × số_người_đặt_giá)
 *           + w_price × hạng%(giá hiện tại rẻ so với giá chốt trung vị cùng danh mục)
 *           + w_time  × hạng%(sắp kết thúc)
 * </pre>
 *
 * <ul>
 *   <li>hạng% = {@code PERCENT_RANK()} trong tập phiên đang xếp (0 = thấp nhất, 1 = cao nhất).</li>
 *   <li>Chỉ xếp phiên {@code ACTIVE} chưa hết giờ; bid chỉ tính khi {@code validity_status = 'VALID'}.</li>
 *   <li>Giá hiện tại = bid hợp lệ cao nhất, chưa có bid thì lấy giá khởi điểm.</li>
 *   <li>Giá chốt trung vị = trung vị giá thắng của các phiên đã kết thúc (FINISHED / ENDED) cùng danh mục.
 *       Danh mục chưa có phiên kết thúc nhận hạng giá trung tính 0.5.</li>
 *   <li>{@code categoryId = null}: xếp chung toàn sàn (GLOBAL); có giá trị: chỉ xếp trong danh mục đó (CATEGORY).</li>
 * </ul>
 */
@Repository
public class PopularityRepository {

    /** Một dòng kết quả xếp hạng. */
    public record HotAuctionScore(
        Long auctionId,
        Long categoryId,
        double hotScore,
        double activityRank,
        double priceRank,
        double timeRank
    ) {}

    static final String HOT_SCORE_SQL = """
    WITH active AS (
        SELECT a.id AS auction_id, p.category_id, a.end_at, a.starting_price
        FROM auction a
        JOIN product p ON p.id = a.product_id
        WHERE a.status = 'ACTIVE'
          AND a.end_at > :now
          AND (CAST(:categoryId AS BIGINT) IS NULL OR p.category_id = CAST(:categoryId AS BIGINT))
    ),
    stats AS (
        SELECT b.auction_id,
               COUNT(*) AS bid_count,
               COUNT(DISTINCT b.bidder_id) AS bidder_count,
               MAX(b.bid_amount) AS max_bid
        FROM bid b
        WHERE b.validity_status = 'VALID'
          AND b.auction_id IN (SELECT auction_id FROM active)
        GROUP BY b.auction_id
    ),
    medians AS (
        SELECT ep.category_id,
               PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY wb.bid_amount) AS median_price
        FROM auction_result r
        JOIN bid wb ON wb.id = r.winning_bid_id
        JOIN auction ea ON ea.id = r.auction_id
        JOIN product ep ON ep.id = ea.product_id
        WHERE ea.status IN ('FINISHED', 'ENDED')
          AND ep.category_id IN (SELECT category_id FROM active)
        GROUP BY ep.category_id
    ),
    base AS (
        SELECT ac.auction_id,
               ac.category_id,
               ac.end_at,
               COALESCE(s.bid_count, 0) + :wBidder * COALESCE(s.bidder_count, 0) AS activity,
               CASE
                   WHEN m.median_price IS NULL OR m.median_price <= 0 THEN NULL
                   ELSE COALESCE(s.max_bid, ac.starting_price) / CAST(m.median_price AS NUMERIC)
               END AS price_ratio
        FROM active ac
        LEFT JOIN stats s ON s.auction_id = ac.auction_id
        LEFT JOIN medians m ON m.category_id = ac.category_id
    ),
    ranked AS (
        SELECT auction_id,
               category_id,
               PERCENT_RANK() OVER (ORDER BY activity ASC) AS activity_rank,
               CASE
                   WHEN price_ratio IS NULL THEN 0.5
                   ELSE PERCENT_RANK() OVER (PARTITION BY (price_ratio IS NULL) ORDER BY price_ratio DESC)
               END AS price_rank,
               PERCENT_RANK() OVER (ORDER BY end_at DESC) AS time_rank
        FROM base
    )
    SELECT auction_id,
           category_id,
           activity_rank + :wPrice * price_rank + :wTime * time_rank AS hot_score,
           activity_rank,
           price_rank,
           time_rank
    FROM ranked
    ORDER BY hot_score DESC, time_rank DESC, auction_id ASC
    LIMIT :limit
    """;

    static final String ACTIVE_CATEGORIES_SQL = """
    SELECT DISTINCT p.category_id
    FROM auction a
    JOIN product p ON p.id = a.product_id
    WHERE a.status = 'ACTIVE' AND a.end_at > :now
    ORDER BY p.category_id
    """;

    private final NamedParameterJdbcTemplate jdbc;

    public PopularityRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Xếp hạng phiên đang diễn ra.
     *
     * @param now thời điểm tính (UTC), truyền từ Java để test được
     * @param categoryId null = toàn sàn
     */
    public List<HotAuctionScore> findHotAuctions(Instant now, double wBidder, double wPrice, double wTime, Long categoryId, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
            .addValue("now", toDbTime(now))
            .addValue("wBidder", wBidder)
            .addValue("wPrice", wPrice)
            .addValue("wTime", wTime)
            .addValue("categoryId", categoryId, java.sql.Types.BIGINT)
            .addValue("limit", Math.max(1, limit));
        return jdbc.query(HOT_SCORE_SQL, params, (rs, i) ->
            new HotAuctionScore(
                rs.getLong("auction_id"),
                rs.getLong("category_id"),
                rs.getDouble("hot_score"),
                rs.getDouble("activity_rank"),
                rs.getDouble("price_rank"),
                rs.getDouble("time_rank")
            )
        );
    }

    /** Các danh mục đang có ít nhất một phiên ACTIVE chưa hết giờ. */
    public List<Long> findActiveCategoryIds(Instant now) {
        return jdbc.queryForList(ACTIVE_CATEGORIES_SQL, new MapSqlParameterSource("now", toDbTime(now)), Long.class);
    }

    /** Cột thời gian lưu dạng timestamp không múi giờ theo UTC (hibernate.jdbc.time_zone = UTC). */
    private static LocalDateTime toDbTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
