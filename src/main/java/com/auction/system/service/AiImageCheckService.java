package com.auction.system.service;

import com.auction.system.domain.ImageAnalysis;
import com.auction.system.domain.ProductImage;
import com.auction.system.repository.ImageAnalysisRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stub service for AI-generated image detection.
 */
@Service
@Transactional
public class AiImageCheckService {

    public static final String STATUS_PASSED = "PASSED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_PENDING = "PENDING";

    private final ImageAnalysisRepository imageAnalysisRepository;

    public AiImageCheckService(ImageAnalysisRepository imageAnalysisRepository) {
        this.imageAnalysisRepository = imageAnalysisRepository;
    }

    public ImageAnalysis analyzeImage(ProductImage productImage) {
        // TODO: Tích hợp dịch vụ AI kiểm tra ảnh thật (phát hiện ảnh do AI tạo) thay thế stub hiện tại
        ImageAnalysis analysis = new ImageAnalysis();
        analysis.setImageId(productImage.getId());
        analysis.setIsAiGenerated(false);
        analysis.setAnalyzedAt(Instant.now());
        return imageAnalysisRepository.save(analysis);
    }

    @Transactional(readOnly = true)
    public String computeAiCheckStatus(List<ProductImage> images, Map<Long, ImageAnalysis> latestAnalysisByImageId) {
        if (images == null || images.isEmpty()) {
            return STATUS_PENDING;
        }
        boolean hasMissingAnalysis = false;
        for (ProductImage image : images) {
            ImageAnalysis analysis = latestAnalysisByImageId.get(image.getId());
            if (analysis == null) {
                hasMissingAnalysis = true;
            } else if (Boolean.TRUE.equals(analysis.getIsAiGenerated())) {
                return STATUS_FAILED;
            }
        }
        return hasMissingAnalysis ? STATUS_PENDING : STATUS_PASSED;
    }
}
