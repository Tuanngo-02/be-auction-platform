package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.service.dto.FileUploadResponseDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Tải tệp lên Cloudinary bằng Signed Upload (preset + SHA-1 signature) sử dụng Java HttpClient chuẩn.
 */
@Service
public class CloudinaryStorageService {

    private static final Logger LOG = LoggerFactory.getLogger(CloudinaryStorageService.class);
    private static final String ENTITY_NAME = "file";

    private final ApplicationProperties applicationProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;

    public CloudinaryStorageService(ApplicationProperties applicationProperties) {
        this.applicationProperties = applicationProperties;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    public boolean isConfigured() {
        ApplicationProperties.Cloudinary cfg = applicationProperties.getCloudinary();
        return (
            cfg != null &&
            StringUtils.isNotBlank(cleanValue(cfg.getCloudName())) &&
            StringUtils.isNotBlank(cleanValue(cfg.getApiKey())) &&
            StringUtils.isNotBlank(cleanValue(cfg.getApiSecret()))
        );
    }

    public FileUploadResponseDTO upload(byte[] content, String fileName, String contentType, String purpose) {
        ApplicationProperties.Cloudinary cfg = applicationProperties.getCloudinary();
        String cloudName = cleanValue(cfg.getCloudName());
        String apiKey = cleanValue(cfg.getApiKey());
        String apiSecret = cleanValue(cfg.getApiSecret());
        String uploadPreset = cleanValue(cfg.getUploadPreset());

        String folder = resolveFolder(cfg.getFolderPrefix(), purpose);
        String resourceType = "application/pdf".equalsIgnoreCase(contentType) ? "raw" : "image";
        String timestamp = String.valueOf(Instant.now().getEpochSecond());

        TreeMap<String, String> signedParams = new TreeMap<>();
        signedParams.put("folder", folder);
        signedParams.put("timestamp", timestamp);
        if (StringUtils.isNotBlank(uploadPreset)) {
            signedParams.put("upload_preset", uploadPreset);
        }

        String signature = signParams(signedParams, apiSecret);
        String boundary = "----AuctionHubCloudinary" + UUID.randomUUID().toString().replace("-", "");
        byte[] body = buildMultipartBody(boundary, signedParams, apiKey, signature, fileName, contentType, content);

        String endpoint = "https://api.cloudinary.com/v1_1/%s/%s/upload".formatted(cloudName, resourceType);
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(endpoint))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                LOG.error("Cloudinary upload failed ({}): {}", response.statusCode(), response.body());
                String cloudErr = extractCloudinaryError(response.body());
                String message = StringUtils.isNotBlank(cloudErr)
                    ? "Không thể tải tệp lên Cloudinary: " + cloudErr
                    : "Không thể tải tệp lên Cloudinary (HTTP " + response.statusCode() + ")";
                throw new BadRequestServiceException(message, ENTITY_NAME, "cloudinaryuploadfailed");
            }
            JsonNode json = objectMapper.readTree(response.body());
            String secureUrl = json.path("secure_url").asText("");
            String publicId = json.path("public_id").asText(fileName);
            long bytes = json.path("bytes").asLong(content.length);
            if (StringUtils.isBlank(secureUrl)) {
                throw new BadRequestServiceException("Phản hồi Cloudinary không hợp lệ", ENTITY_NAME, "cloudinaryinvalidresponse");
            }
            return new FileUploadResponseDTO(secureUrl, publicId, bytes);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BadRequestServiceException("Quá trình tải tệp lên Cloudinary bị gián đoạn", ENTITY_NAME, "cloudinaryinterrupted");
        } catch (IOException ex) {
            LOG.error("Cloudinary upload I/O error", ex);
            throw new BadRequestServiceException("Lỗi kết nối khi tải tệp lên Cloudinary", ENTITY_NAME, "cloudinaryioerror");
        }
    }

    private String cleanValue(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) || (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private String extractCloudinaryError(String responseBody) {
        if (StringUtils.isBlank(responseBody)) {
            return null;
        }
        try {
            return objectMapper.readTree(responseBody).path("error").path("message").asText(null);
        } catch (Exception ignored) {
            return null;
        }
    }

    String signParams(TreeMap<String, String> params, String apiSecret) {
        String toSign =
            params
                .entrySet()
                .stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&")) + apiSecret;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(toSign.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append("%02x".formatted(b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-1 algorithm unavailable", ex);
        }
    }

    String resolveFolder(String prefix, String purpose) {
        String base = StringUtils.isBlank(prefix) ? "auctionhub" : prefix.trim();
        return switch (purpose) {
            case "AVATAR" -> base + "/avatars";
            case "EVIDENCE" -> base + "/evidences";
            default -> base + "/products";
        };
    }

    private byte[] buildMultipartBody(
        String boundary,
        Map<String, String> signedParams,
        String apiKey,
        String signature,
        String fileName,
        String contentType,
        byte[] fileContent
    ) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (Map.Entry<String, String> entry : signedParams.entrySet()) {
                writeFormField(out, boundary, entry.getKey(), entry.getValue());
            }
            writeFormField(out, boundary, "api_key", apiKey);
            writeFormField(out, boundary, "signature", signature);

            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(
                ("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n").getBytes(StandardCharsets.UTF_8)
            );
            out.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(fileContent);
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to build multipart body", ex);
        }
    }

    private void writeFormField(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }
}
