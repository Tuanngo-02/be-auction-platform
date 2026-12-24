package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.ImageAnalysis;
import com.auction.system.domain.ProductImage;
import com.auction.system.repository.ImageAnalysisRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
    void isTrustedImageUrlAcceptsOnlyOwnUploadUrls() {
        ApplicationProperties props = new ApplicationProperties();
        props.getCloudinary().setCloudName("demo-cloud");
        AiImageCheckService service = new AiImageCheckService(
            imageAnalysisRepository,
            props,
            new ObjectMapper(),
            null,
            mock(HttpClient.class)
        );

        assertThat(service.isTrustedImageUrl("/api/files/0b8f-uuid.png")).isTrue();
        assertThat(service.isTrustedImageUrl("https://res.cloudinary.com/demo-cloud/image/upload/v1/auctionhub/products/a.jpg")).isTrue();

        assertThat(service.isTrustedImageUrl("/api/files/../x.png")).isFalse();
        assertThat(service.isTrustedImageUrl("/api/files/a.pdf")).isFalse();
        assertThat(service.isTrustedImageUrl("https://res.cloudinary.com/other-cloud/image/upload/v1/a.jpg")).isFalse();
        assertThat(service.isTrustedImageUrl("http://res.cloudinary.com/demo-cloud/image/upload/v1/a.jpg")).isFalse();
        assertThat(service.isTrustedImageUrl("https://res.cloudinary.com@evil.com/demo-cloud/image/upload/a.jpg")).isFalse();
        assertThat(service.isTrustedImageUrl("https://res.cloudinary.com:8443/demo-cloud/image/upload/a.jpg")).isFalse();
        assertThat(service.isTrustedImageUrl("http://169.254.169.254/latest/meta-data")).isFalse();
        assertThat(service.isTrustedImageUrl(null)).isFalse();

        // Không cấu hình Cloudinary → chỉ nhận ảnh lưu cục bộ
        assertThat(aiImageCheckService.isTrustedImageUrl("https://res.cloudinary.com/demo-cloud/image/upload/v1/a.jpg")).isFalse();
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

    @Test
    void verifyProductImageBytesBeforeUploadAllowsRealImageAndBlocksAiOrUnavailable() throws Exception {
        ApplicationProperties props = new ApplicationProperties();
        props.getAiImage().setEnabled(true);
        props.getAiImage().setServiceUrl("http://localhost:8000");
        props.getAiImage().setThreshold(0.85);

        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<String> realResp = mock(HttpResponse.class);
        when(realResp.statusCode()).thenReturn(200);
        when(realResp.body()).thenReturn("{\"isAiGenerated\":false,\"fakeProbability\":0.21}");

        @SuppressWarnings("unchecked")
        HttpResponse<String> fakeResp = mock(HttpResponse.class);
        when(fakeResp.statusCode()).thenReturn(200);
        when(fakeResp.body()).thenReturn("{\"isAiGenerated\":true,\"fakeProbability\":0.91}");

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AiImageCheckService enabledService = new AiImageCheckService(
            imageAnalysisRepository,
            props,
            new ObjectMapper(),
            null,
            httpClient,
            null,
            new AiMetrics(registry)
        );

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
            .thenReturn(realResp)
            .thenReturn(fakeResp)
            .thenThrow(new IOException("Connection refused"));

        // Real image passes
        enabledService.verifyProductImageBytesBeforeUpload("real.jpg", "image/jpeg", new byte[] { 1, 2, 3 });

        // >= 85% AI image blocked before Cloudinary
        assertThatThrownBy(() -> enabledService.verifyProductImageBytesBeforeUpload("fake.jpg", "image/jpeg", new byte[] { 1, 2, 3 }))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("91%");

        // AI service unavailable blocked before Cloudinary
        assertThatThrownBy(() -> enabledService.verifyProductImageBytesBeforeUpload("err.jpg", "image/jpeg", new byte[] { 1, 2, 3 }))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("Không thể kiểm tra xác thực ảnh AI");

        // Một ảnh thật, một ảnh AI; lần lỗi chỉ tính là lỗi gọi dịch vụ, không tính là kết quả ảnh
        assertThat(registry.get(AiMetrics.IMAGE_RESULTS).tag("result", "real").counter().count()).isEqualTo(1);
        assertThat(registry.get(AiMetrics.IMAGE_RESULTS).tag("result", "ai_generated").counter().count()).isEqualTo(1);
        assertThat(registry.get(AiMetrics.REQUESTS).tags("service", "image-check", "outcome", "error").timer().count()).isEqualTo(1);
    }

    @Test
    void lambdaFunctionUrlRequestsAreSignedWithSigV4() throws Exception {
        ApplicationProperties props = new ApplicationProperties();
        props.getAiImage().setEnabled(true);
        props.getAiImage().setServiceUrl("https://abc123xyz.lambda-url.ap-southeast-1.on.aws/");
        props.getAiImage().setThreshold(0.85);

        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn("{\"isAiGenerated\":false,\"fakeProbability\":0.10}");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);

        LambdaUrlSigner signer = new LambdaUrlSigner(() ->
            software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(
                software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create("AKIDEXAMPLE", "secretKeyExample")
            )
        );
        AiImageCheckService service = new AiImageCheckService(
            imageAnalysisRepository,
            props,
            new ObjectMapper(),
            null,
            httpClient,
            signer,
            AiMetrics.noop()
        );

        service.verifyProductImageBytesBeforeUpload("real.jpg", "image/jpeg", new byte[] { 1, 2, 3 });

        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any(HttpResponse.BodyHandler.class));
        HttpRequest sent = captor.getValue();
        assertThat(sent.uri().toString()).isEqualTo("https://abc123xyz.lambda-url.ap-southeast-1.on.aws/predict");
        assertThat(sent.headers().firstValue("Authorization")).hasValueSatisfying(value ->
            assertThat(value).startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/").contains("/ap-southeast-1/lambda/aws4_request")
        );
        assertThat(sent.headers().firstValue("Content-Type")).hasValueSatisfying(value ->
            assertThat(value).startsWith("multipart/form-data; boundary=")
        );
    }

    @Test
    void computeAiCheckStatusReturnsNeedsReviewWhenAnyImageExceeds60PercentAndNoneFailed() {
        ProductImage img1 = buildImage(1L);
        ProductImage img2 = buildImage(2L);
        ImageAnalysis normal = buildAnalysis(1L, false);
        normal.setAiProbability(new BigDecimal("25.50"));
        ImageAnalysis review = buildAnalysis(2L, false);
        review.setAiProbability(new BigDecimal("68.00"));

        String status = aiImageCheckService.computeAiCheckStatus(List.of(img1, img2), Map.of(1L, normal, 2L, review));

        assertThat(status).isEqualTo(AiImageCheckService.STATUS_NEEDS_REVIEW);
        assertThat(aiImageCheckService.isNeedsManualReview(review)).isTrue();
        assertThat(aiImageCheckService.isNeedsManualReview(normal)).isFalse();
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
