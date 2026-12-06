package com.auction.system.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Dựng dữ liệu cho test "Phiên hot" bằng SQL thuần (chạy trong transaction của test nên tự rollback).
 *
 * <p>Danh mục X có 3 phiên đã kết thúc với giá chốt 8 / 10 / 12 triệu, nên giá chốt trung vị = 10 triệu, và 5 phiên ACTIVE:
 *
 * <pre>
 * Phiên | bid hợp lệ (người) | hoạt động | giá hiện tại     | giá/trung vị | còn lại | hạng HĐ | hạng giá | hạng TG | điểm
 * B     | 0 (0) + 1 bid lỗi  | 0         | 5tr (khởi điểm)  | 0.5          | 1 giờ   | 0       | 1        | 1       | 5
 * D     | 1 (1)              | 2         | 7tr              | 0.7          | 2 giờ   | 0.25    | 0.75     | 0.75    | 4
 * A     | 2 (1)              | 3         | 9tr              | 0.9          | 3 giờ   | 0.5     | 0.5      | 0.5     | 3
 * C     | 2 (2)              | 4         | 11tr             | 1.1          | 4 giờ   | 0.75    | 0.25     | 0.25    | 2
 * E     | 3 (2)              | 5         | 13tr             | 1.3          | 5 giờ   | 1       | 0        | 0       | 1
 * </pre>
 *
 * Kèm phiên nhiễu: F (PAUSED) và G (ACTIVE nhưng đã quá giờ) phải bị loại.
 * Danh mục Y chưa có phiên kết thúc (2 phiên), danh mục Z chỉ có 1 phiên.
 */
public final class PopularitySeed {

    public static final long SELLER = 9_900_000L;
    public static final long U1 = 9_900_001L;
    public static final long U2 = 9_900_002L;
    public static final long U3 = 9_900_003L;

    public static final long CAT_X = 9_900_010L;
    public static final long CAT_Y = 9_900_011L;
    public static final long CAT_Z = 9_900_012L;

    public static final long A = 9_900_101L;
    public static final long B = 9_900_102L;
    public static final long C = 9_900_103L;
    public static final long D = 9_900_104L;
    public static final long E = 9_900_105L;
    public static final long F_PAUSED = 9_900_106L;
    public static final long G_EXPIRED = 9_900_107L;
    public static final long Y1 = 9_900_111L;
    public static final long Y2 = 9_900_112L;
    public static final long Z1 = 9_900_121L;

    private static final BigDecimal MILLION = new BigDecimal("1000000");

    private final JdbcTemplate jdbc;
    private final Instant now;
    private long nextId = 9_900_500L;
    private long nextBidId = 9_900_800L;

    public PopularitySeed(JdbcTemplate jdbc, Instant now) {
        this.jdbc = jdbc;
        this.now = now.truncatedTo(ChronoUnit.SECONDS);
    }

    public Instant now() {
        return now;
    }

    /** Tạm đưa mọi phiên ACTIVE có sẵn về PAUSED để chế độ GLOBAL chỉ còn dữ liệu của test (rollback sau test). */
    public PopularitySeed isolateFromExistingAuctions() {
        jdbc.update("UPDATE auction SET status = 'PAUSED' WHERE status = 'ACTIVE'");
        return this;
    }

    public PopularitySeed seedAll() {
        user(SELLER);
        user(U1);
        user(U2);
        user(U3);
        category(CAT_X, "Popularity IT X");
        category(CAT_Y, "Popularity IT Y");
        category(CAT_Z, "Popularity IT Z");

        // Phiên đã kết thúc của danh mục X: giá chốt 8, 10, 12 triệu → trung vị 10 triệu.
        finished(CAT_X, 8);
        finished(CAT_X, 10);
        finished(CAT_X, 12);

        auction(B, CAT_X, "ACTIVE", 5, 1);
        bid(B, U1, 20, "INVALID"); // bid không hợp lệ: không tính vào hoạt động hay giá

        auction(D, CAT_X, "ACTIVE", 1, 2);
        bid(D, U1, 7, "VALID");

        auction(A, CAT_X, "ACTIVE", 1, 3);
        bid(A, U1, 8, "VALID");
        bid(A, U1, 9, "VALID");

        auction(C, CAT_X, "ACTIVE", 1, 4);
        bid(C, U1, 10, "VALID");
        bid(C, U2, 11, "VALID");

        auction(E, CAT_X, "ACTIVE", 1, 5);
        bid(E, U1, 11, "VALID");
        bid(E, U2, 12, "VALID");
        bid(E, U1, 13, "VALID");

        auction(F_PAUSED, CAT_X, "PAUSED", 1, 1);
        bid(F_PAUSED, U1, 30, "VALID");
        auction(G_EXPIRED, CAT_X, "ACTIVE", 1, -1);
        bid(G_EXPIRED, U1, 30, "VALID");

        // Danh mục Y: chưa có phiên kết thúc → hạng giá trung tính 0.5.
        auction(Y1, CAT_Y, "ACTIVE", 1, 6);
        bid(Y1, U3, 2, "VALID");
        auction(Y2, CAT_Y, "ACTIVE", 1, 7);

        // Danh mục Z: chỉ có một phiên.
        auction(Z1, CAT_Z, "ACTIVE", 1, 8);
        return this;
    }

    private void user(long id) {
        jdbc.update(
            "INSERT INTO jhi_user (id, login, password_hash, activated, created_by) VALUES (?, ?, ?, true, 'test')",
            id,
            "popularity_it_" + id,
            "$2a$10$VEjxo0jq2YG9Rbk2HmX9S.k1uZBGYUHdUcid3g/vfiEl7lwWgOH/K"
        );
    }

    private void category(long id, String name) {
        jdbc.update("INSERT INTO category (id, category_name) VALUES (?, ?)", id, name);
    }

    private long product(long categoryId) {
        long id = nextId++;
        jdbc.update(
            "INSERT INTO product (id, seller_id, category_id, product_information, approval_status) VALUES (?, ?, ?, ?, 'APPROVED')",
            id,
            SELLER,
            categoryId,
            "Sản phẩm test " + id
        );
        return id;
    }

    private void auction(long id, long categoryId, String status, long startingMillions, long endInHours) {
        long productId = product(categoryId);
        jdbc.update(
            "INSERT INTO auction (id, product_id, starting_price, bid_increment, start_at, end_at, status) VALUES (?, ?, ?, ?, ?, ?, ?)",
            id,
            productId,
            MILLION.multiply(BigDecimal.valueOf(startingMillions)),
            new BigDecimal("100000"),
            db(now.minus(1, ChronoUnit.DAYS)),
            db(now.plus(endInHours, ChronoUnit.HOURS)),
            status
        );
    }

    private long bid(long auctionId, long bidderId, long millions, String validity) {
        jdbc.update(
            "INSERT INTO auction_participation (auction_id, bidder_id, eligibility_status) VALUES (?, ?, 'ELIGIBLE') ON CONFLICT DO NOTHING",
            auctionId,
            bidderId
        );
        long id = nextBidId++;
        jdbc.update(
            "INSERT INTO bid (id, auction_id, bidder_id, bid_amount, placed_at, validity_status) VALUES (?, ?, ?, ?, ?, ?)",
            id,
            auctionId,
            bidderId,
            MILLION.multiply(BigDecimal.valueOf(millions)),
            db(now.minus(30, ChronoUnit.MINUTES)),
            validity
        );
        return id;
    }

    private void finished(long categoryId, long winningMillions) {
        long auctionId = nextId++;
        long productId = product(categoryId);
        jdbc.update(
            "INSERT INTO auction (id, product_id, starting_price, bid_increment, start_at, end_at, status) VALUES (?, ?, ?, ?, ?, ?, 'FINISHED')",
            auctionId,
            productId,
            MILLION,
            new BigDecimal("100000"),
            db(now.minus(3, ChronoUnit.DAYS)),
            db(now.minus(2, ChronoUnit.DAYS))
        );
        long winningBid = bid(auctionId, U3, winningMillions, "VALID");
        jdbc.update("INSERT INTO auction_result (auction_id, winning_bid_id) VALUES (?, ?)", auctionId, winningBid);
    }

    private static LocalDateTime db(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
