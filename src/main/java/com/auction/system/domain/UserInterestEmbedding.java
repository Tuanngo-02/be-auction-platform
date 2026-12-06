package com.auction.system.domain;

import jakarta.persistence.*;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Vector sở thích của người dùng (bảng {@code user_interest_embedding}), sinh từ tên danh mục đã chọn + từ khóa. */
@Entity
@Table(name = "user_interest_embedding")
public class UserInterestEmbedding implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "model", length = 100, nullable = false)
    private String model;

    @Column(name = "source_hash", length = 64, nullable = false)
    private String sourceHash;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "embedding", columnDefinition = "real[]", nullable = false)
    private float[] embedding;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UserInterestEmbedding() {}

    public UserInterestEmbedding(Long userId, String model, String sourceHash, float[] embedding, Instant updatedAt) {
        this.userId = userId;
        this.model = model;
        this.sourceHash = sourceHash;
        this.embedding = embedding;
        this.updatedAt = updatedAt;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getSourceHash() {
        return sourceHash;
    }

    public void setSourceHash(String sourceHash) {
        this.sourceHash = sourceHash;
    }

    public float[] getEmbedding() {
        return embedding;
    }

    public void setEmbedding(float[] embedding) {
        this.embedding = embedding;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
