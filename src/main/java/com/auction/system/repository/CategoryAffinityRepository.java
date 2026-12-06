package com.auction.system.repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Liên kết giữa các danh mục cho "Khám phá theo danh mục liên quan".
 *
 * <pre>
 * Hành động "đã quan tâm": VIEW, WATCH, JOIN, BID của người đã đăng nhập trong lookback_days ngày,
 * kể cả phiên đã kết thúc (danh mục tồn tại lâu dài); không tính UNWATCH, không tính khách.
 * n(c)        = số người khác nhau đã quan tâm danh mục c
 * C(c1, c2)   = số người khác nhau đã quan tâm cả c1 và c2
 * sim(c1, c2) = C / (n(c1) + n(c2) − C)          (Jaccard)
 * Chỉ trả cặp có C ≥ minCoUsers (mỗi cặp có cả hai chiều a→b và b→a).
 * </pre>
 */
@Repository
public class CategoryAffinityRepository {

    /** Một cặp (a → b). */
    public record CategoryPair(Long categoryA, Long categoryB, long coUsers, long usersA, long usersB, double sim) {}

    private static final String SQL = """
    WITH uc AS (
        SELECT DISTINCT ue.user_id, p.category_id
        FROM user_event ue
        JOIN auction a ON a.id = ue.auction_id
        JOIN product p ON p.id = a.product_id
        WHERE ue.user_id IS NOT NULL
          AND p.category_id IS NOT NULL
          AND ue.event_type IN ('VIEW', 'WATCH', 'JOIN', 'BID')
          AND ue.created_at >= :since
    ),
    n AS (
        SELECT category_id, COUNT(*) AS n_users FROM uc GROUP BY category_id
    ),
    pairs AS (
        SELECT x.category_id AS a, y.category_id AS b, COUNT(*) AS c
        FROM uc x
        JOIN uc y ON x.user_id = y.user_id AND x.category_id <> y.category_id
        GROUP BY x.category_id, y.category_id
    )
    SELECT p.a, p.b, p.c, na.n_users AS n_a, nb.n_users AS n_b,
           p.c::float / (na.n_users + nb.n_users - p.c) AS sim
    FROM pairs p
    JOIN n na ON na.category_id = p.a
    JOIN n nb ON nb.category_id = p.b
    WHERE p.c >= :minCoUsers
    ORDER BY p.a, sim DESC, p.c DESC, p.b
    """;

    private final NamedParameterJdbcTemplate jdbc;

    public CategoryAffinityRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<CategoryPair> findPairs(Instant since, int minCoUsers) {
        MapSqlParameterSource params = new MapSqlParameterSource()
            .addValue("since", LocalDateTime.ofInstant(since, ZoneOffset.UTC))
            .addValue("minCoUsers", minCoUsers);
        return jdbc.query(SQL, params, (rs, rowNum) ->
            new CategoryPair(rs.getLong("a"), rs.getLong("b"), rs.getLong("c"), rs.getLong("n_a"), rs.getLong("n_b"), rs.getDouble("sim"))
        );
    }

    /** id → tên của mọi danh mục. */
    public Map<Long, String> findCategoryNames() {
        Map<Long, String> names = new LinkedHashMap<>();
        jdbc.getJdbcTemplate().query("SELECT id, category_name FROM category ORDER BY id", rs -> {
            names.put(rs.getLong("id"), rs.getString("category_name"));
        });
        return names;
    }
}
