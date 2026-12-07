package com.auction.system.repository;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SellerVerificationImageRepository {

    public record Image(String mediaType, byte[] bytes) {}

    private final JdbcClient jdbc;

    public SellerVerificationImageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void save(Long userId, String side, Image image) {
        jdbc.sql("""
            INSERT INTO seller_verification_image (user_id, side, media_type, image_data)
            VALUES (:user, :side, :type, :data)
            ON CONFLICT (user_id, side) DO UPDATE SET media_type = EXCLUDED.media_type, image_data = EXCLUDED.image_data
            """)
            .param("user", userId)
            .param("side", side)
            .param("type", image.mediaType())
            .param("data", image.bytes())
            .update();
    }

    public void delete(Long userId) {
        jdbc.sql("DELETE FROM seller_verification_image WHERE user_id = :user").param("user", userId).update();
    }

    public Optional<Image> find(Long userId, long revision, String side) {
        return jdbc.sql("""
            SELECT i.media_type, i.image_data
            FROM seller_verification_image i JOIN jhi_user u ON u.id = i.user_id
            WHERE i.user_id = :user AND i.side = :side AND u.seller_verification_revision = :revision
            """)
            .param("user", userId)
            .param("side", side)
            .param("revision", revision)
            .query((rs, row) -> new Image(rs.getString("media_type"), rs.getBytes("image_data")))
            .optional();
    }
}
