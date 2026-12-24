package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Gọi {@code ai-recommend-service} (FastAPI) để lấy vector nội dung sản phẩm.
 * Mọi lỗi (dịch vụ tắt, timeout, dữ liệu lạ) chỉ được ghi log và trả kết quả rỗng, không làm hỏng luồng chính.
 */
@Service
public class AiRecommendClient {

    private static final Logger LOG = LoggerFactory.getLogger(AiRecommendClient.class);

    /** Một sản phẩm gửi sang /embed. */
    public record EmbedItem(Long id, String name, String brand, String description) {}

    private final ApplicationProperties.AiRecommend props;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    /** Ký SigV4 khi service-url là Lambda Function URL (AWS_IAM); URL khác giữ nguyên. */
    private final LambdaUrlSigner lambdaUrlSigner;
    private final AiMetrics aiMetrics;

    @Autowired
    public AiRecommendClient(ApplicationProperties applicationProperties, AiMetrics aiMetrics) {
        this(applicationProperties, new ObjectMapper(), null, null, aiMetrics);
    }

    AiRecommendClient(ApplicationProperties applicationProperties, ObjectMapper objectMapper, HttpClient httpClient) {
        this(applicationProperties, objectMapper, httpClient, null, AiMetrics.noop());
    }

    AiRecommendClient(
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper,
        HttpClient httpClient,
        LambdaUrlSigner lambdaUrlSigner,
        AiMetrics aiMetrics
    ) {
        this.aiMetrics = aiMetrics;
        this.lambdaUrlSigner = lambdaUrlSigner != null ? lambdaUrlSigner : LambdaUrlSigner.withDefaultCredentials();
        this.props = applicationProperties != null ? applicationProperties.getAiRecommend() : new ApplicationProperties.AiRecommend();
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.httpClient =
            httpClient != null
                ? httpClient
                : HttpClient.newBuilder()
                      .version(HttpClient.Version.HTTP_1_1)
                      .connectTimeout(Duration.ofMillis(Math.max(1000L, props.getTimeoutMs())))
                      .build();
    }

    /** Tên mô hình đang chạy (GET /health); rỗng nếu dịch vụ chưa sẵn sàng. */
    public Optional<String> currentModel() {
        try {
            URI uri = URI.create(baseUrl() + "/health");
            HttpRequest request = lambdaUrlSigner
                .sign(HttpRequest.newBuilder().uri(uri).timeout(timeout()).GET(), uri, "GET", Map.of(), null)
                .build();
            HttpResponse<String> response = aiMetrics.sendHealthCheck(AiMetrics.RECOMMEND, httpClient, request);
            if (response.statusCode() != 200) {
                LOG.debug("AI recommend service not ready: status {}", response.statusCode());
                return Optional.empty();
            }
            String model = objectMapper.readTree(response.body()).path("model").asText(null);
            return Optional.ofNullable(StringUtils.trimToNull(model));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            LOG.debug("AI recommend service unreachable: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** POST /embed. Trả về productId → vector; rỗng khi lỗi. */
    public Map<Long, float[]> embed(List<EmbedItem> items) {
        if (items == null || items.isEmpty()) {
            return Map.of();
        }
        try {
            ObjectNode body = objectMapper.createObjectNode();
            ArrayNode array = body.putArray("items");
            for (EmbedItem item : items) {
                ObjectNode node = array.addObject();
                node.put("id", item.id());
                node.put("name", item.name());
                node.put("brand", item.brand());
                node.put("description", item.description());
            }
            byte[] json = objectMapper.writeValueAsBytes(body);
            URI uri = URI.create(baseUrl() + "/embed");
            HttpRequest request = lambdaUrlSigner
                .sign(
                    HttpRequest.newBuilder()
                        .uri(uri)
                        .timeout(timeout())
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(json)),
                    uri,
                    "POST",
                    Map.of("Content-Type", "application/json"),
                    json
                )
                .build();
            HttpResponse<String> response = aiMetrics.send(AiMetrics.RECOMMEND, httpClient, request);
            if (response.statusCode() != 200) {
                LOG.warn(
                    "AI recommend /embed returned status {} body={}",
                    response.statusCode(),
                    StringUtils.abbreviate(response.body(), 300)
                );
                return Map.of();
            }
            Map<Long, float[]> raw = new LinkedHashMap<>();
            for (JsonNode node : objectMapper.readTree(response.body()).path("items")) {
                JsonNode vector = node.path("embedding");
                if (!node.hasNonNull("id") || !vector.isArray() || vector.isEmpty()) {
                    continue;
                }
                float[] values = new float[vector.size()];
                for (int i = 0; i < values.length; i++) {
                    JsonNode x = vector.get(i);
                    values[i] = x.isNumber() ? (float) x.asDouble() : Float.NaN;
                }
                raw.put(node.get("id").asLong(), values);
            }
            return validated(raw);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (Exception e) {
            LOG.warn("AI recommend /embed failed: {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * Kiểm tra vector ngay khi nhận: bỏ vector sai số chiều (so với số chiều phổ biến nhất trong lô), có NaN/Infinity hoặc độ dài 0;
     * vector còn lại được chuẩn hóa L2 một lần (dot = cosine ở mọi nơi dùng).
     */
    static Map<Long, float[]> validated(Map<Long, float[]> raw) {
        Map<Integer, Integer> dimCount = new HashMap<>();
        raw.values().forEach(v -> dimCount.merge(v.length, 1, Integer::sum));
        int dim = dimCount.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(0);
        Map<Long, float[]> result = new LinkedHashMap<>();
        int rejected = 0;
        for (Map.Entry<Long, float[]> e : raw.entrySet()) {
            float[] v = ProductVectorCache.sanitize(e.getValue(), dim);
            if (v == null) {
                rejected++;
            } else {
                result.put(e.getKey(), v);
            }
        }
        if (rejected > 0) {
            LOG.warn("AI recommend /embed: bỏ {} vector không hợp lệ (sai số chiều / NaN / bằng 0)", rejected);
        }
        return result;
    }

    private Duration timeout() {
        return Duration.ofMillis(Math.max(1000L, props.getTimeoutMs()));
    }

    private String baseUrl() {
        String base = StringUtils.defaultIfBlank(props.getServiceUrl(), "http://localhost:8001").trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }
}
