package com.auction.system.repository;

import com.auction.system.domain.ImageAnalysis;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ImageAnalysisRepository extends JpaRepository<ImageAnalysis, Long> {
    List<ImageAnalysis> findByImageIdInOrderByAnalyzedAtDescIdDesc(Collection<Long> imageIds);

    void deleteByImageId(Long imageId);

    void deleteByImageIdIn(Collection<Long> imageIds);
}
