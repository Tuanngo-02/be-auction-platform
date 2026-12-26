package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.ImageAnalysis;
import com.auction.system.domain.ProductImage;
import com.auction.system.repository.ImageAnalysisRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
    public static final String STATUS_NEEDS_REVIEW = "NEEDS_REVIEW";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_PENDING = "PENDING";

    /** Đường dẫn ảnh lưu cục bộ do {@link FileStorageService} sinh ra: {@code /api/files/<tên tệp an toàn>.<đuôi ảnh>}. */
    static final String LOCAL_FILE_PREFIX = "/api/files/";
    private static final Pattern LOCAL_IMAGE_NAME_PATTERN = Pattern.compile(
        "^[A-Za-z0-9_-][A-Za-z0-9._-]*\\.(jpg|jpeg|png|webp|gif)$",
        Pattern.CASE_INSENSITIVE
    );
    private static final String CLOUDINARY_HOST = "res.cloudinary.com";

    private final ImageAnalysisRepository imageAnalysisRepository;
    private final ApplicationProperties.AiImage aiImageProps;
    private final ObjectMapper objectMapper;
    private final FileStorageService fileStorageService;
    private final HttpClient httpClient;
    /** Ký SigV4 khi service-url là Lambda Function URL (AWS_IAM); URL khác giữ nguyên. */
    private final LambdaUrlSigner lambdaUrlSigner;
    private final AiMetrics aiMetrics;
    /** Cloud name Cloudinary đã cấu hình (rỗng = không chấp nhận URL Cloudinary). */
    private final String cloudinaryCloudName;

    public AiImageCheckService(ImageAnalysisRepository imageAnalysisRepository) {
        this(imageAnalysisRepository, new ApplicationProperties(), new ObjectMapper(), null, null);
    }

    @Autowired
    public AiImageCheckService(
        ImageAnalysisRepository imageAnalysisRepository,
        ApplicationProperties applicationProperties,
        FileStorageService fileStorageService,
        AiMetrics aiMetrics
    ) {
        this(imageAnalysisRepository, applicationProperties, new ObjectMapper(), fileStorageService, null, null, aiMetrics);
    }

    AiImageCheckService(
        ImageAnalysisRepository imageAnalysisRepository,
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper,
        FileStorageService fileStorageService,
        HttpClient httpClient
    ) {
        this(imageAnalysisRepository, applicationProperties, objectMapper, fileStorageService, httpClient, null, AiMetrics.noop());
    }

    AiImageCheckService(
        ImageAnalysisRepository imageAnalysisRepository,
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper,
        FileStorageService fileStorageService,
        HttpClient httpClient,
        LambdaUrlSigner lambdaUrlSigner,
        AiMetrics aiMetrics
    ) {
        this.aiMetrics = aiMetrics;
        this.lambdaUrlSigner = lambdaUrlSigner != null ? lambdaUrlSigner : LambdaUrlSigner.withDefaultCredentials();
        this.imageAnalysisRepository = imageAnalysisRepository;
        this.aiImageProps = applicationProperties != null ? applicationProperties.getAiImage() : new ApplicationProperties.AiImage();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.fileStorageService = fileStorageService;
        this.cloudinaryCloudName =
            applicationProperties != null && applicationProperties.getCloudinary() != null
                ? cleanConfigValue(applicationProperties.getCloudinary().getCloudName())
                : "";
        this.httpClient =
            httpClient != null
                ? httpClient
                : HttpClient.newBuilder()
                      .version(HttpClient.Version.HTTP_1_1)
                      .connectTimeout(Duration.ofMillis(Math.max(1000L, this.aiImageProps.getTimeoutMs())))
                      .build();
    }

    /**
     * Kiểm tra trực tiếp dữ liệu ảnh trước khi lưu lên Cloudinary/ổ đĩa để tránh tốn dung lượng nếu bị chặn.
     * Không chạy trong transaction để lời gọi HTTP chặn không giữ kết nối DB.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiCheckResult verifyProductImageBytesBeforeUpload(String originalFilename, String contentType, byte[] imageBytes) {
        if (!aiImageProps.isEnabled()) {
            return new AiCheckResult(false, false, 0.0, null, false);
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new BadRequestServiceException("Tệp tải lên không được để trống", ENTITY_NAME, "fileempty");
        }
        PredictionResult result = callPredictMultipart(originalFilename, contentType, imageBytes);
        enforceThreshold(result);
        boolean needsReview = result.fakeProbability() > aiImageProps.getReviewThreshold();
        String label = needsReview ? "NEEDS_REVIEW" : "Real";
        return new AiCheckResult(true, false, result.fakeProbability(), label, needsReview);
    }

    public ImageAnalysis analyzeImage(ProductImage productImage) {
        AiCheckResult checkResult = predictImageCheck(productImage != null ? productImage.getImageUrl() : null);
        return saveAnalysis(productImage.getId(), checkResult);
    }

    /**
     * Gọi dịch vụ AI cho một ảnh sản phẩm (không ghi DB, không chạy trong transaction).
     * Ném {@link BadRequestServiceException} nếu ảnh bị phát hiện do AI tạo hoặc dịch vụ không khả dụng.
     *
     * @return {@code false} nếu ảnh hợp lệ (hoặc tính năng kiểm tra AI đang tắt).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean predictAiGenerated(String imageUrl) {
        return predictImageCheck(imageUrl).aiGenerated();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiCheckResult predictImageCheck(String imageUrl) {
        if (!aiImageProps.isEnabled()) {
            return new AiCheckResult(false, false, 0.0, null, false);
        }
        if (StringUtils.isBlank(imageUrl)) {
            throw new BadRequestServiceException("Đường dẫn ảnh sản phẩm không hợp lệ", ENTITY_NAME, "invalidimageurl");
        }
        PredictionResult result = analyzeByUrlOrLocalStorage(imageUrl.trim());
        enforceThreshold(result);
        boolean aiGenerated = result.isAiGenerated(aiImageProps.getThreshold());
        boolean needsReview = !aiGenerated && result.fakeProbability() > aiImageProps.getReviewThreshold();
        String label = aiGenerated ? "Fake(AI)" : needsReview ? "NEEDS_REVIEW" : "Real";
        return new AiCheckResult(true, aiGenerated, result.fakeProbability(), label, needsReview);
    }

    /** Lưu kết quả phân tích AI của một ảnh (đã tính trước bằng {@link #predictAiGenerated(String)}). */
    public ImageAnalysis saveAnalysis(Long imageId, boolean aiGenerated) {
        return saveAnalysis(imageId, new AiCheckResult(false, aiGenerated, 0.0, null, false));
    }

    public ImageAnalysis saveAnalysis(Long imageId, AiCheckResult checkResult) {
        ImageAnalysis analysis = new ImageAnalysis();
        analysis.setImageId(imageId);
        analysis.setIsAiGenerated(checkResult != null && checkResult.aiGenerated());
        if (checkResult != null && checkResult.checked()) {
            analysis.setAiProbability(toPercent(checkResult.fakeProbability()));
        }
        analysis.setAnalyzedAt(Instant.now());
        return imageAnalysisRepository.save(analysis);
    }

    public boolean isNeedsManualReview(ImageAnalysis analysis) {
        if (analysis == null || Boolean.TRUE.equals(analysis.getIsAiGenerated()) || analysis.getAiProbability() == null) {
            return false;
        }
        BigDecimal reviewThresholdPercent = toPercent(aiImageProps.getReviewThreshold());
        return analysis.getAiProbability().compareTo(reviewThresholdPercent) > 0;
    }

    /**
     * Chỉ chấp nhận URL ảnh do luồng tải lên của hệ thống sinh ra (chặn SSRF / né kiểm duyệt bằng URL tùy ý):
     * <ul>
     *   <li>đường dẫn tương đối {@code /api/files/<tên tệp>} (lưu cục bộ);</li>
     *   <li>{@code https://res.cloudinary.com/<cloud name đã cấu hình>/image/upload/...}.</li>
     * </ul>
     */
    public boolean isTrustedImageUrl(String imageUrl) {
        if (StringUtils.isBlank(imageUrl)) {
            return false;
        }
        String url = imageUrl.trim();
        if (url.startsWith(LOCAL_FILE_PREFIX)) {
            String fileName = url.substring(LOCAL_FILE_PREFIX.length());
            return !fileName.contains("..") && LOCAL_IMAGE_NAME_PATTERN.matcher(fileName).matches();
        }
        return isTrustedCloudinaryUrl(url);
    }

    private boolean isTrustedCloudinaryUrl(String url) {
        if (StringUtils.isBlank(cloudinaryCloudName) || url.contains("..") || url.contains("\\") || url.contains("@")) {
            return false;
        }
        try {
            URI uri = new URI(url);
            if (
                !"https".equalsIgnoreCase(uri.getScheme()) ||
                uri.getHost() == null ||
                !CLOUDINARY_HOST.equals(uri.getHost().toLowerCase(Locale.ROOT)) ||
                uri.getPort() != -1 ||
                uri.getRawUserInfo() != null ||
                uri.getRawQuery() != null ||
                uri.getRawFragment() != null
            ) {
                return false;
            }
            String path = uri.getRawPath();
            return path != null && path.startsWith("/" + cloudinaryCloudName + "/image/upload/");
        } catch (Exception ex) {
            return false;
        }
    }

    /** Bỏ khoảng trắng và dấu nháy bao quanh giá trị cấu hình (giống CloudinaryStorageService). */
    private static String cleanConfigValue(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (
            trimmed.length() >= 2 &&
            ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) || (trimmed.startsWith("'") && trimmed.endsWith("'")))
        ) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    @Transactional(readOnly = true)
    public String computeAiCheckStatus(List<ProductImage> images, Map<Long, ImageAnalysis> latestAnalysisByImageId) {
        if (images == null || images.isEmpty()) {
            return STATUS_PENDING;
        }
        boolean hasMissingAnalysis = false;
        boolean hasNeedsReview = false;
        for (ProductImage image : images) {
            ImageAnalysis analysis = latestAnalysisByImageId.get(image.getId());
            if (analysis == null) {
                hasMissingAnalysis = true;
            } else if (Boolean.TRUE.equals(analysis.getIsAiGenerated())) {
                return STATUS_FAILED;
            } else if (isNeedsManualReview(analysis)) {
                hasNeedsReview = true;
            }
        }
        if (hasNeedsReview) {
            return STATUS_NEEDS_REVIEW;
        }
        return hasMissingAnalysis ? STATUS_PENDING : STATUS_PASSED;
    }

    private PredictionResult analyzeByUrlOrLocalStorage(String imageUrl) {
        // Phòng thủ nhiều lớp: không bao giờ gửi URL ngoài danh sách tin cậy sang dịch vụ AI
        if (!isTrustedImageUrl(imageUrl)) {
            throw new BadRequestServiceException("Đường dẫn ảnh sản phẩm không hợp lệ", ENTITY_NAME, "invalidimageurl");
        }
        if (imageUrl.startsWith(LOCAL_FILE_PREFIX)) {
            if (fileStorageService == null) {
                throw new BadRequestServiceException(
                    "Không thể kiểm tra xác thực ảnh AI lúc này, vui lòng thử lại sau",
                    ENTITY_NAME,
                    "aicheckunavailable"
                );
            }
            String fileName = imageUrl.substring(LOCAL_FILE_PREFIX.length());
            FileStorageService.StoredFile stored = fileStorageService.load(fileName);
            return callPredictMultipart(fileName, stored.contentType(), stored.content());
        }
        return callPredictUrl(imageUrl);
    }

    private void enforceThreshold(PredictionResult result) {
        boolean aiGenerated = result.isAiGenerated(aiImageProps.getThreshold());
        boolean needsReview = result.fakeProbability() > aiImageProps.getReviewThreshold();
        aiMetrics.recordImageResult(aiGenerated ? "ai_generated" : needsReview ? "needs_review" : "real");
        if (aiGenerated) {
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
            out.write(
                ("Content-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\n").getBytes(StandardCharsets.UTF_8)
            );
            out.write(("Content-Type: " + safeType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(imageBytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            body = out.toByteArray();
        } catch (IOException ex) {
            throw new BadRequestServiceException("Không thể đóng gói ảnh gửi kiểm tra AI", ENTITY_NAME, "aicheckunavailable");
        }

        URI uri = URI.create(normalizeBaseUrl() + "/predict");
        String multipartType = "multipart/form-data; boundary=" + boundary;
        HttpRequest request;
        try {
            request = lambdaUrlSigner
                .sign(
                    HttpRequest.newBuilder()
                        .uri(uri)
                        .timeout(Duration.ofMillis(Math.max(1000L, aiImageProps.getTimeoutMs())))
                        .header("Content-Type", multipartType)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body)),
                    uri,
                    "POST",
                    Map.of("Content-Type", multipartType),
                    body
                )
                .build();
        } catch (RuntimeException ex) {
            LOG.warn("Failed to sign AI image request: {}", ex.toString());
            throw new BadRequestServiceException(
                "Không thể kiểm tra xác thực ảnh AI lúc này, vui lòng thử lại sau",
                ENTITY_NAME,
                "aicheckunavailable"
            );
        }

        return executePredictionRequest(request);
    }

    private PredictionResult callPredictUrl(String imageUrl) {
        try {
            byte[] jsonBody = objectMapper.writeValueAsBytes(Map.of("imageUrl", imageUrl));
            URI uri = URI.create(normalizeBaseUrl() + "/predict-url");
            HttpRequest request = lambdaUrlSigner
                .sign(
                    HttpRequest.newBuilder()
                        .uri(uri)
                        .timeout(Duration.ofMillis(Math.max(1000L, aiImageProps.getTimeoutMs())))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(jsonBody)),
                    uri,
                    "POST",
                    Map.of("Content-Type", "application/json"),
                    jsonBody
                )
                .build();
            return executePredictionRequest(request);
        } catch (BadRequestServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            LOG.warn("Failed to serialize AI check URL request: {}", ex.getMessage());
            throw new BadRequestServiceException(
                "Không thể kiểm tra xác thực ảnh AI lúc này, vui lòng thử lại sau",
                ENTITY_NAME,
                "aicheckunavailable"
            );
        }
    }

    private PredictionResult executePredictionRequest(HttpRequest request) {
        try {
            HttpResponse<String> response = aiMetrics.send(AiMetrics.IMAGE_CHECK, httpClient, request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                LOG.warn("AI image service returned status {} body={}", response.statusCode(), response.body());
                if (response.statusCode() == 400 && StringUtils.contains(response.body(), "Invalid image content")) {
                    throw new BadRequestServiceException("Tệp ảnh bị lỗi hoặc không đúng cấu trúc", ENTITY_NAME, "invalidimagecontent");
                }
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

    private BigDecimal toPercent(double probability) {
        double clamped = Math.max(0.0, Math.min(1.0, probability));
        return BigDecimal.valueOf(clamped * 100.0).setScale(2, RoundingMode.HALF_UP);
    }

    public record AiCheckResult(boolean checked, boolean aiGenerated, double fakeProbability, String label, boolean needsReview) {}

    private record PredictionResult(boolean isAiGenerated, double fakeProbability) {
        boolean isAiGenerated(double threshold) {
            return isAiGenerated || fakeProbability >= threshold;
        }
    }
}
