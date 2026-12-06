package com.auction.system.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Dữ liệu kiểm chứng liên kết danh mục (SQL thuần, chạy trong transaction của test nên tự rollback).
 *
 * <pre>
 * Người     | Hành động
 * u1–u4     | xem phiên Đồng hồ (WATCH_ENDED, đã kết thúc) và phiên Máy ảnh (CAMERA)
 * u5, u6    | chỉ xem phiên Đồng hồ
 * u7, u8    | xem phiên Gốm sứ và phiên Tranh
 * u9        | UNWATCH một phiên Trang sức (không tính)
 * khách     | xem Đồng hồ và Máy ảnh (không tính)
 *
 * n(Đồng hồ) = 6, n(Máy ảnh) = 4, C = 4 → sim = 4 / (6 + 4 − 4) = 0.667
 * Gốm sứ – Tranh: C = 2 &lt; 3 → không có cặp; Trang sức: không có người nào.
 * </pre>
 */
public final class CategoryAffinitySeed {

    public static final long SELLER = 9_600_000L;
    public static final long[] USERS = {
        9_600_001L,
        9_600_002L,
        9_600_003L,
        9_600_004L,
        9_600_005L,
        9_600_006L,
        9_600_007L,
        9_600_008L,
        9_600_009L,
    };

    public static final long CAT_WATCH = 9_600_010L;
    public static final long CAT_CAMERA = 9_600_011L;
    public static final long CAT_CERAMIC = 9_600_012L;
    public static final long CAT_PAINTING = 9_600_013L;
    public static final long CAT_JEWEL = 9_600_014L;

    public static final long WATCH_ENDED = 9_600_101L;
    public static final long CAMERA = 9_600_102L;
    public static final long CERAMIC = 9_600_103L;
    public static final long PAINTING = 9_600_104L;
    public static final long JEWEL = 9_600_105L;
    /** Phiên Máy ảnh ACTIVE thứ hai (không có hành vi), dùng cho test "Dành cho bạn". */
    public static final long CAMERA_2 = 9_600_106L;

    private final JdbcTemplate jdbc;
    private final Instant now;

    public CategoryAffinitySeed(JdbcTemplate jdbc, Instant now) {
        this.jdbc = jdbc;
        this.now = now.truncatedTo(ChronoUnit.SECONDS);
    }

    public Instant now() {
        return now;
    }

    public CategoryAffinitySeed seedAll() {
        user(SELLER);
        for (long u : USERS) {
            user(u);
        }
        category(CAT_WATCH, "CF Đồng hồ");
        category(CAT_CAMERA, "CF Máy ảnh");
        category(CAT_CERAMIC, "CF Gốm sứ");
        category(CAT_PAINTING, "CF Tranh");
        category(CAT_JEWEL, "CF Trang sức");

        auction(WATCH_ENDED, CAT_WATCH, "FINISHED", -1);
        auction(CAMERA, CAT_CAMERA, "ACTIVE", 48);
        auction(CERAMIC, CAT_CERAMIC, "ACTIVE", 48);
        auction(PAINTING, CAT_PAINTING, "ACTIVE", 48);
        auction(JEWEL, CAT_JEWEL, "ACTIVE", 48);
        auction(CAMERA_2, CAT_CAMERA, "ACTIVE", 48);

        Instant t = now.minus(10, ChronoUnit.DAYS);
        for (int i = 0; i < 4; i++) {
            event(USERS[i], WATCH_ENDED, "VIEW", t);
            event(USERS[i], CAMERA, "VIEW", t.plus(1, ChronoUnit.DAYS));
        }
        event(USERS[4], WATCH_ENDED, "WATCH", t);
        event(USERS[5], WATCH_ENDED, "BID", t);
        for (int i = 6; i < 8; i++) {
            event(USERS[i], CERAMIC, "VIEW", t);
            event(USERS[i], PAINTING, "VIEW", t);
        }
        event(USERS[8], JEWEL, "UNWATCH", t);
        event(null, WATCH_ENDED, "VIEW", t);
        event(null, CAMERA, "VIEW", t);
        return this;
    }

    public void event(Long userId, long auctionId, String type, Instant at) {
        jdbc.update(
            "INSERT INTO user_event (user_id, auction_id, event_type, created_at) VALUES (?, ?, ?, ?)",
            userId,
            auctionId,
            type,
            db(at)
        );
    }

    private void user(long id) {
        jdbc.update(
            "INSERT INTO jhi_user (id, login, password_hash, activated, created_by) VALUES (?, ?, ?, true, 'test')",
            id,
            "cat_aff_it_" + id,
            "$2a$10$VEjxo0jq2YG9Rbk2HmX9S.k1uZBGYUHdUcid3g/vfiEl7lwWgOH/K"
        );
    }

    private void category(long id, String name) {
        jdbc.update("INSERT INTO category (id, category_name) VALUES (?, ?)", id, name);
    }

    private void auction(long id, long categoryId, String status, long endInHours) {
        long productId = id + 1000;
        jdbc.update(
            "INSERT INTO product (id, seller_id, category_id, product_information, approval_status) VALUES (?, ?, ?, ?, 'APPROVED')",
            productId,
            SELLER,
            categoryId,
            "Sản phẩm " + id
        );
        jdbc.update(
            "INSERT INTO auction (id, product_id, starting_price, bid_increment, start_at, end_at, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
            id,
            productId,
            new BigDecimal("1000000"),
            new BigDecimal("100000"),
            db(now.minus(20, ChronoUnit.DAYS)),
            db(now.plus(endInHours, ChronoUnit.HOURS)),
            status
        );
    }

    private static LocalDateTime db(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
