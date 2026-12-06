package com.auction.system.repository;

import com.auction.system.domain.ProductEmbedding;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductEmbeddingRepository extends JpaRepository<ProductEmbedding, Long> {
    /** Thông tin để biết sản phẩm nào cần sinh lại vector (không nạp cột embedding). */
    interface EmbeddingStateProjection {
        Long getProductId();
        String getModel();
        String getSourceHash();
    }

    @Query("select e.productId as productId, e.model as model, e.sourceHash as sourceHash from ProductEmbedding e")
    List<EmbeddingStateProjection> findAllStates();

    List<ProductEmbedding> findByModel(String model);
}
