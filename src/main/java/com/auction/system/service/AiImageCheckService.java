package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.ImageAnalysis;
import com.auction.system.domain.ProductImage;
import com.auction.system.repository.ImageAnalysisRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service kiểm tra ảnh thật / ảnh do AI tạo thông qua {@code ai-image-service} (ONNX Runtime).
 */
@Service
@Transactional
public class AiImageCheckService {

    private static final Logger LOG = LoggerFactory.getLogger(AiImageCheckService.class);
    private static final String ENTITY_NAME = "file";

    public static final String STATUS_PASSED = "PASSED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_PENDING = "PENDING";

    private final ImageAnalysisRepository imageAnalysisRepository;
    private final ApplicationProperties.AiImage aiImageProps;
    private final ObjectMapper objectMapper;
    private final FileStorageService fileStorageService;
    private final HttpClient httpClient;

    public AiImageCheckService(ImageAnalysisRepository imageAnalysisRepository) {
        this(imageAnalysisRepository, new ApplicationProperties(), new ObjectMapper(), null, null);
    }

    @Autowired
    public AiImageCheckService(
        ImageAnalysisRepository imageAnalysisRepository,
        ApplicationProperties applicationProperties,
        FileStorageService fileStorageService
    ) {
        this(imageAnalysisRepository, applicationProperties, new ObjectMapper(), fileStorageService, null);
    }

    AiImageCheckService(
        ImageAnalysisRepository imageAnalysisRepository,
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper,
        FileStorageService fileStorageService,
        HttpClient httpClient
    ) {
        this.imageAnalysisRepository = imageAnalysisRepository;
        this.aiImageProps = applicationProperties != null ? applicationProperties.getAiImage() : new ApplicationProperties.AiImage();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.fileStorageService = fileStorageService;
        this.httpClient = httpClient != null
            ? httpClient
            : HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(Math.max(1000L, this.aiImageProps.getTimeoutMs())))
                .build();
    }

    /**
     * Kiểm tra trực tiếp dữ liệu ảnh trước khi lưu lên Cloudinary/ổ đĩa để tránh tốn dung lượng nếu bị chặn.
     */
    public AiCheckResult verifyProductImageBytesBeforeUpload(String originalFilename, String contentType, byte[] imageBytes) {
        if (!aiImageProps.isEnabled()) {
            return new AiCheckResult(false, false, 0.0, null);
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new BadRequestServiceException("Tệp tải lên không được để trống", ENTITY_NAME, "fileempty");
        }
        PredictionResult result = callPredictMultipart(originalFilename, contentType, imageBytes);
        enforceThreshold(result);
        return new AiCheckResult(true, false, result.fakeProbability(), "Real");
    }

    public ImageAnalysis analyzeImage(ProductImage productImage) {
        boolean aiGenerated = false;
        if (aiImageProps.isEnabled()) {
            String url = productImage != null ? productImage.getImageUrl() : null;
            if (StringUtils.isBlank(url)) {
                throw new BadRequestServiceException("Đường dẫn ảnh sản phẩm không hợp lệ", ENTITY_NAME, "invalidimageurl");
            }
            PredictionResult result = analyzeByUrlOrLocalStorage(url.trim());
            enforceThreshold(result);
            aiGenerated = result.isAiGenerated(aiImageProps.getThreshold());
        }

        ImageAnalysis analysis = new ImageAnalysis();
        analysis.setImageId(productImage.getId());
        analysis.setIsAiGenerated(aiGenerated);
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

    private PredictionResult analyzeByUrlOrLocalStorage(String imageUrl) {
        if (imageUrl.startsWith("/api/files/") && fileStorageService != null) {
            String fileName = imageUrl.substring("/api/files/".length());
            FileStorageService.StoredFile stored = fileStorageService.load(fileName);
            return callPredictMultipart(fileName, stored.contentType(), stored.content());
        }
        return callPredictUrl(imageUrl);
    }

    private void enforceThreshold(PredictionResult result) {
        if (result.isAiGenerated(aiImageProps.getThreshold())) {
            long percent = Math.round(result.fakeProbability() * 100.0);
            throw new BadRequestServiceException(
                "Ảnh bị từ chối vì hệ thống phát hiện dấu hiệu ảnh do AI tạo (xác suất " + percent + "%)",
                ENTITY_NAME,
                "aigeneratedimage"
            );
        }
    }

    private PredictionResult callPredictMultipart(String filename, String contentType, byte[] imageBytes) {
        String boundary = "----AuctionHubAiBoundary" + UUID.randomUUID().toString().replace("-", "");
        String safeName = StringUtils.defaultIfBlank(filename, "image.jpg").replace("\"", "");
        String safeType = StringUtils.defaultIfBlank(contentType, "application/octet-stream");

        byte[] body;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Type: " + safeType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(imageBytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            body = out.toByteArray();
        } catch (IOException ex) {
            throw new BadRequestServiceException("Không thể đóng gói ảnh gửi kiểm tra AI", ENTITY_NAME, "aicheckunavailable");
        }

        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(normalizeBaseUrl() + "/predict"))
            .timeout(Duration.ofMillis(Math.max(1000L, aiImageProps.getTimeoutMs())))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();

        return executePredictionRequest(request);
    }

    private PredictionResult callPredictUrl(String imageUrl) {
        try {
            String jsonBody = objectMapper.writeValueAsString(Map.of("imageUrl", imageUrl));
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(normalizeBaseUrl() + "/predict-url"))
                .timeout(Duration.ofMillis(Math.max(1000L, aiImageProps.getTimeoutMs())))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
            return executePredictionRequest(request);
        } catch (BadRequestServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            LOG.warn("Failed to serialize AI check URL request: {}", ex.getMessage());
            throw new BadRequestServiceException("Không thể kiểm tra xác thực ảnh AI lúc này, vui lòng thử lại sau", ENTITY_NAME, "aicheckunavailable");
        }
    }

    private PredictionResult executePredictionRequest(HttpRequest request) {
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                LOG.warn("AI image service returned status {} body={}", response.statusCode(), response.body());
                throw new BadRequestServiceException(
                    "Không thể kiểm tra xác thực ảnh AI lúc này, vui lòng thử lại sau",
                    ENTITY_NAME,
                    "aicheckunavailable"
                );
            }
            JsonNode root = objectMapper.readTree(response.body());
            boolean isAi = root.path("isAiGenerated").asBoolean(false);
            double prob = root.path("fakeProbability").asDouble(0.0);
            return new PredictionResult(isAi, prob);
        } catch (BadRequestServiceException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BadRequestServiceException(
                "Quá trình kiểm tra xác thực ảnh AI bị gián đoạn, vui lòng thử lại",
                ENTITY_NAME,
                "aicheckunavailable"
            );
        } catch (Exception ex) {
            LOG.warn("AI image service call failed: {}", ex.toString(), ex);
            throw new BadRequestServiceException(
                "Không thể kiểm tra xác thực ảnh AI lúc này, vui lòng thử lại sau",
                ENTITY_NAME,
                "aicheckunavailable"
            );
        }
    }

    private String normalizeBaseUrl() {
        String base = StringUtils.defaultIfBlank(aiImageProps.getServiceUrl(), "http://localhost:8000").trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    public record AiCheckResult(boolean checked, boolean aiGenerated, double fakeProbability, String label) {}

    private record PredictionResult(boolean isAiGenerated, double fakeProbability) {
        boolean isAiGenerated(double threshold) {
            return isAiGenerated || fakeProbability >= threshold;
        }
    }
}
