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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

    @Autowired
    public AiRecommendClient(ApplicationProperties applicationProperties) {
        this(applicationProperties, new ObjectMapper(), null);
    }

    AiRecommendClient(ApplicationProperties applicationProperties, ObjectMapper objectMapper, HttpClient httpClient) {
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
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(baseUrl() + "/health"))
            .timeout(timeout())
            .GET()
            .build();
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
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
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/embed"))
                .timeout(timeout())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                LOG.warn(
                    "AI recommend /embed returned status {} body={}",
                    response.statusCode(),
                    StringUtils.abbreviate(response.body(), 300)
                );
                return Map.of();
            }
            Map<Long, float[]> result = new LinkedHashMap<>();
            for (JsonNode node : objectMapper.readTree(response.body()).path("items")) {
                JsonNode vector = node.path("embedding");
                if (!node.hasNonNull("id") || !vector.isArray() || vector.isEmpty()) {
                    continue;
                }
                float[] values = new float[vector.size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = (float) vector.get(i).asDouble();
                }
                result.put(node.get("id").asLong(), values);
            }
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (Exception e) {
            LOG.warn("AI recommend /embed failed: {}", e.getMessage());
            return Map.of();
        }
    }

    private Duration timeout() {
        return Duration.ofMillis(Math.max(1000L, props.getTimeoutMs()));
    }

    private String baseUrl() {
        String base = StringUtils.defaultIfBlank(props.getServiceUrl(), "http://localhost:8001").trim();
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }
}
