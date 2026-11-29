package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.auction.system.domain.ImageAnalysis;
import com.auction.system.domain.ProductImage;
import com.auction.system.repository.ImageAnalysisRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for {@link AiImageCheckService}.
 */
@ExtendWith(MockitoExtension.class)
class AiImageCheckServiceTest {

    @Mock
    private ImageAnalysisRepository imageAnalysisRepository;

    private AiImageCheckService aiImageCheckService;

    @BeforeEach
    void setUp() {
        aiImageCheckService = new AiImageCheckService(imageAnalysisRepository);
    }

    @Test
    void analyzeImageSavesNonAiAnalysisForProductImage() {
        ProductImage image = buildImage(101L);
        when(imageAnalysisRepository.save(any(ImageAnalysis.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ImageAnalysis result = aiImageCheckService.analyzeImage(image);

        ArgumentCaptor<ImageAnalysis> captor = ArgumentCaptor.forClass(ImageAnalysis.class);
        verify(imageAnalysisRepository).save(captor.capture());
        ImageAnalysis saved = captor.getValue();

        assertThat(saved.getImageId()).isEqualTo(101L);
        assertThat(saved.getIsAiGenerated()).isFalse();
        assertThat(saved.getAnalyzedAt()).isNotNull();
        assertThat(result).isSameAs(saved);
    }

    @Test
    void computeAiCheckStatusReturnsPendingWhenImagesNullOrEmpty() {
        assertThat(aiImageCheckService.computeAiCheckStatus(null, Map.of())).isEqualTo(AiImageCheckService.STATUS_PENDING);
        assertThat(aiImageCheckService.computeAiCheckStatus(List.of(), Map.of())).isEqualTo(AiImageCheckService.STATUS_PENDING);
    }

    @Test
    void computeAiCheckStatusReturnsPassedWhenAllImagesAreNotAiGenerated() {
        ProductImage img1 = buildImage(1L);
        ProductImage img2 = buildImage(2L);
        Map<Long, ImageAnalysis> analyses = Map.of(1L, buildAnalysis(1L, false), 2L, buildAnalysis(2L, false));

        String status = aiImageCheckService.computeAiCheckStatus(List.of(img1, img2), analyses);

        assertThat(status).isEqualTo(AiImageCheckService.STATUS_PASSED);
    }

    @Test
    void computeAiCheckStatusReturnsPendingWhenAnalysisIsMissingAndNoneFailed() {
        ProductImage img1 = buildImage(1L);
        ProductImage img2 = buildImage(2L);
        Map<Long, ImageAnalysis> analyses = Map.of(1L, buildAnalysis(1L, false));

        String status = aiImageCheckService.computeAiCheckStatus(List.of(img1, img2), analyses);

        assertThat(status).isEqualTo(AiImageCheckService.STATUS_PENDING);
    }

    @Test
    void computeAiCheckStatusReturnsFailedWhenAiGeneratedPresentAlongsideMissingAnalysis() {
        ProductImage missingImage = buildImage(1L);
        ProductImage aiImage = buildImage(2L);
        Map<Long, ImageAnalysis> analyses = Map.of(2L, buildAnalysis(2L, true));

        assertThat(aiImageCheckService.computeAiCheckStatus(List.of(missingImage, aiImage), analyses)).isEqualTo(
            AiImageCheckService.STATUS_FAILED
        );
        assertThat(aiImageCheckService.computeAiCheckStatus(List.of(aiImage, missingImage), analyses)).isEqualTo(
            AiImageCheckService.STATUS_FAILED
        );
    }

    private ProductImage buildImage(Long id) {
        ProductImage image = new ProductImage();
        image.setId(id);
        image.setProductId(10L);
        image.setImageUrl("/api/files/" + id + ".png");
        return image;
    }

    private ImageAnalysis buildAnalysis(Long imageId, boolean isAiGenerated) {
        ImageAnalysis analysis = new ImageAnalysis();
        analysis.setImageId(imageId);
        analysis.setIsAiGenerated(isAiGenerated);
        return analysis;
    }
}
