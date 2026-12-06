package com.auction.system.repository;

import com.auction.system.domain.UserInterestEmbedding;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserInterestEmbeddingRepository extends JpaRepository<UserInterestEmbedding, Long> {
    /** Thông tin để biết người dùng nào cần sinh lại vector (không nạp cột embedding). */
    interface EmbeddingStateProjection {
        Long getUserId();
        String getModel();
        String getSourceHash();
    }

    @Query("select e.userId as userId, e.model as model, e.sourceHash as sourceHash from UserInterestEmbedding e")
    List<EmbeddingStateProjection> findAllStates();

    /** Như {@link #findAllStates()} nhưng chỉ cho các người dùng được chỉ định. */
    @Query(
        "select e.userId as userId, e.model as model, e.sourceHash as sourceHash from UserInterestEmbedding e where e.userId in :userIds"
    )
    List<EmbeddingStateProjection> findStatesByUserIds(@Param("userIds") Collection<Long> userIds);
}
