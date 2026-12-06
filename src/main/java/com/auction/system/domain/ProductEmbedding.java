package com.auction.system.domain;

import jakarta.persistence.*;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Vector nội dung của một sản phẩm (bảng {@code product_embedding}), do ai-recommend-service sinh ra. */
@Entity
@Table(name = "product_embedding")
public class ProductEmbedding implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "model", length = 100, nullable = false)
    private String model;

    @Column(name = "source_hash", length = 64, nullable = false)
    private String sourceHash;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "embedding", columnDefinition = "real[]", nullable = false)
    private float[] embedding;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public ProductEmbedding() {}

    public ProductEmbedding(Long productId, String model, String sourceHash, float[] embedding, Instant updatedAt) {
        this.productId = productId;
        this.model = model;
        this.sourceHash = sourceHash;
        this.embedding = embedding;
        this.updatedAt = updatedAt;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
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
