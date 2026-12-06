package com.auction.system.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Dữ liệu kiểm chứng "Người xem phiên này cũng quan tâm" (SQL thuần, chạy trong transaction của test nên tự rollback).
 *
 * <pre>
 * Người              | Hành động (t0 = 5 ngày trước)
 * u1–u6              | VIEW phiên A (Seiko) lúc t0
 * u1–u4              | VIEW phiên B (Canon AE-1) lúc t0 + 30 phút
 * u1, u2             | WATCH phiên C (Orient) lúc t0 + 40 phút
 * u5                 | VIEW phiên D lúc t0 + 3 ngày (ngoài cửa sổ 24 giờ)
 * u6                 | UNWATCH phiên E lúc t0 + 10 phút (không tính)
 * u1–u3              | VIEW phiên F (PAUSED) lúc t0 + 20 phút (không ACTIVE: không tính)
 * khách (user NULL)  | VIEW A và B
 *
 * n(A) = 6, n(B) = 4, n(C) = 2
 * sim(A, B) = 4 / (6 + 4 − 4) = 0.667
 * sim(A, C) = 2 / (6 + 2 − 2) = 0.333
 * </pre>
 *
 * Phiên G, H, K (ACTIVE) không có hành vi nào, dùng cho các test cần thêm phiên.
 */
public final class CfSeed {

    public static final long SELLER = 9_700_000L;
    public static final long[] USERS = { 9_700_001L, 9_700_002L, 9_700_003L, 9_700_004L, 9_700_005L, 9_700_006L };
    public static final long CATEGORY = 9_700_010L;

    public static final long A = 9_700_101L;
    public static final long B = 9_700_102L;
    public static final long C = 9_700_103L;
    public static final long D = 9_700_104L;
    public static final long E = 9_700_105L;
    public static final long F_PAUSED = 9_700_106L;
    public static final long G = 9_700_107L;
    public static final long H = 9_700_108L;
    public static final long K = 9_700_109L;

    private final JdbcTemplate jdbc;
    private final Instant now;
    private final Instant t0;
    private long nextProductId = 9_700_500L;

    public CfSeed(JdbcTemplate jdbc, Instant now) {
        this.jdbc = jdbc;
        this.now = now.truncatedTo(ChronoUnit.SECONDS);
        this.t0 = this.now.minus(5, ChronoUnit.DAYS);
    }

    public Instant now() {
        return now;
    }

    public CfSeed seedAll() {
        user(SELLER);
        for (long u : USERS) {
            user(u);
        }
        jdbc.update("INSERT INTO category (id, category_name) VALUES (?, ?)", CATEGORY, "CF IT");
        auction(A, "ACTIVE");
        auction(B, "ACTIVE");
        auction(C, "ACTIVE");
        auction(D, "ACTIVE");
        auction(E, "ACTIVE");
        auction(F_PAUSED, "PAUSED");
        auction(G, "ACTIVE");
        auction(H, "ACTIVE");
        auction(K, "ACTIVE");

        for (int i = 0; i < 6; i++) {
            event(USERS[i], A, "VIEW", t0);
        }
        for (int i = 0; i < 4; i++) {
            event(USERS[i], B, "VIEW", t0.plus(30, ChronoUnit.MINUTES));
        }
        event(USERS[0], C, "WATCH", t0.plus(40, ChronoUnit.MINUTES));
        event(USERS[1], C, "WATCH", t0.plus(40, ChronoUnit.MINUTES));
        event(USERS[4], D, "VIEW", t0.plus(3, ChronoUnit.DAYS));
        event(USERS[5], E, "UNWATCH", t0.plus(10, ChronoUnit.MINUTES));
        for (int i = 0; i < 3; i++) {
            event(USERS[i], F_PAUSED, "VIEW", t0.plus(20, ChronoUnit.MINUTES));
        }
        event(null, A, "VIEW", t0);
        event(null, B, "VIEW", t0.plus(5, ChronoUnit.MINUTES));
        // Xem lại A sau đó: chỉ lần đầu tiên được tính, không tạo thêm người.
        event(USERS[0], A, "BID", t0.plus(1, ChronoUnit.HOURS));
        return this;
    }

    /** Thêm một hành vi tùy ý (test dùng để dựng thêm tình huống). */
    public void event(Long userId, long auctionId, String type, Instant at) {
        jdbc.update(
            "INSERT INTO user_event (user_id, auction_id, event_type, created_at) VALUES (?, ?, ?, ?)",
            userId,
            auctionId,
            type,
            db(at)
        );
    }

    public Instant t0() {
        return t0;
    }

    private void user(long id) {
        jdbc.update(
            "INSERT INTO jhi_user (id, login, password_hash, activated, created_by) VALUES (?, ?, ?, true, 'test')",
            id,
            "cf_it_" + id,
            "$2a$10$VEjxo0jq2YG9Rbk2HmX9S.k1uZBGYUHdUcid3g/vfiEl7lwWgOH/K"
        );
    }

    private void auction(long id, String status) {
        long productId = nextProductId++;
        jdbc.update(
            "INSERT INTO product (id, seller_id, category_id, product_information, approval_status) VALUES (?, ?, ?, ?, 'APPROVED')",
            productId,
            SELLER,
            CATEGORY,
            "Sản phẩm CF " + id
        );
        jdbc.update(
            "INSERT INTO auction (id, product_id, starting_price, bid_increment, start_at, end_at, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
            id,
            productId,
            new BigDecimal("1000000"),
            new BigDecimal("100000"),
            db(now.minus(10, ChronoUnit.DAYS)),
            db(now.plus(2, ChronoUnit.DAYS)),
            status
        );
    }

    private static LocalDateTime db(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
