package com.auction.system.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Gọi chatbot service (FastAPI, thư mục {@code ai-image-service/chatbot}) qua {@code POST /v1/chat}.
 * <p>
 * Cấu hình bằng biến môi trường (không cần sửa application.yml):
 * <ul>
 *   <li>{@code CHATBOT_ENABLED} (mặc định true)</li>
 *   <li>{@code CHATBOT_SERVICE_URL} (mặc định http://localhost:8002)</li>
 *   <li>{@code CHATBOT_TIMEOUT_MS} (mặc định 60000; mỗi câu hỏi có thể gọi model 2 lần)</li>
 * </ul>
 * Mọi lỗi (service tắt, timeout, dữ liệu lạ) được trả về dạng câu trả lời {@code FALLBACK}, không ném lỗi ra controller.
 */
@Service
public class ChatbotClient {

    private static final Logger LOG = LoggerFactory.getLogger(ChatbotClient.class);

    static final String FALLBACK_ANSWER = "Trợ lý AuctionHub đang tạm gián đoạn. Bạn vui lòng thử lại sau ít phút.";

    private final boolean enabled;
    private final String serviceUrl;
    private final Duration timeout;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    /** Ký SigV4 khi service-url là Lambda Function URL (AWS_IAM); URL khác giữ nguyên. */
    private final LambdaUrlSigner lambdaUrlSigner;
    private final AiMetrics aiMetrics;

    @Autowired
    public ChatbotClient(
        @Value("${application.chatbot.enabled:${CHATBOT_ENABLED:true}}") boolean enabled,
        @Value("${application.chatbot.service-url:${CHATBOT_SERVICE_URL:http://localhost:8002}}") String serviceUrl,
        @Value("${application.chatbot.timeout-ms:${CHATBOT_TIMEOUT_MS:60000}}") long timeoutMs,
        AiMetrics aiMetrics
    ) {
        this(enabled, serviceUrl, timeoutMs, null, null, aiMetrics);
    }

    ChatbotClient(
        boolean enabled,
        String serviceUrl,
        long timeoutMs,
        HttpClient httpClient,
        LambdaUrlSigner lambdaUrlSigner,
        AiMetrics aiMetrics
    ) {
        this.aiMetrics = aiMetrics;
        this.enabled = enabled;
        String base = StringUtils.defaultIfBlank(serviceUrl, "http://localhost:8002").trim();
        this.serviceUrl = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        this.timeout = Duration.ofMillis(Math.max(1000L, timeoutMs));
        this.objectMapper = new ObjectMapper();
        this.httpClient =
            httpClient != null
                ? httpClient
                : HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
        this.lambdaUrlSigner = lambdaUrlSigner != null ? lambdaUrlSigner : LambdaUrlSigner.withDefaultCredentials();
    }

    /**
     * Gửi một câu hỏi.
     *
     * @param message   câu hỏi của người dùng
     * @param sessionId mã phiên chat do FE sinh (có thể null)
     * @param clientKey khóa rate limit đã xác thực: {@code user:<id>} hoặc {@code guest:<ip>}
     * @return dữ liệu theo hợp đồng ChatResponse của chatbot (status, route, answer, citations, ...)
     */
    public Map<String, Object> ask(String message, String sessionId, String clientKey) {
        JsonNode response = askRaw(message, sessionId, clientKey);
        if (enabled) {
            JsonNode usage = response.path("usage");
            aiMetrics.recordChatbotResponse(
                response.path("status").asText(),
                usage.path("input_tokens").asLong(0),
                usage.path("output_tokens").asLong(0)
            );
        }
        Map<String, Object> result = toMap(response);
        // Số token chỉ để theo dõi nội bộ, không trả về trình duyệt.
        result.remove("usage");
        return result;
    }

    private JsonNode askRaw(String message, String sessionId, String clientKey) {
        if (!enabled) {
            return fallback("disabled");
        }
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("message", message);
            if (StringUtils.isNotBlank(sessionId)) {
                body.put("session_id", StringUtils.left(sessionId, 128));
            }
            byte[] json = objectMapper.writeValueAsBytes(body);
            URI uri = URI.create(serviceUrl + "/v1/chat");
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "application/json");
            if (StringUtils.isNotBlank(clientKey)) {
                headers.put("X-User-Id", clientKey);
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(timeout)
                .POST(HttpRequest.BodyPublishers.ofByteArray(json));
            headers.forEach(builder::header);
            HttpRequest request = lambdaUrlSigner.sign(builder, uri, "POST", headers, json).build();
            HttpResponse<String> response = aiMetrics.send(AiMetrics.CHATBOT, httpClient, request);
            if (response.statusCode() != 200) {
                LOG.warn(
                    "Chatbot /v1/chat returned status {} body={}",
                    response.statusCode(),
                    StringUtils.abbreviate(response.body(), 300)
                );
                return fallback("upstream_" + response.statusCode());
            }
            JsonNode result = objectMapper.readTree(response.body());
            if (result == null || !result.hasNonNull("status")) {
                LOG.warn("Chatbot /v1/chat returned an unexpected body");
                return fallback("bad_response");
            }
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fallback("interrupted");
        } catch (Exception e) {
            LOG.warn("Chatbot /v1/chat failed: {}", e.getMessage());
            return fallback("unreachable");
        }
    }

    /** true khi chatbot service trả {@code GET /readyz} = 200 (model đã nạp, tài liệu đã index). */
    public boolean isReady() {
        if (!enabled) {
            return false;
        }
        try {
            URI uri = URI.create(serviceUrl + "/readyz");
            HttpRequest request = lambdaUrlSigner
                .sign(HttpRequest.newBuilder().uri(uri).timeout(Duration.ofSeconds(5)).GET(), uri, "GET", Map.of(), null)
                .build();
            return httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            LOG.debug("Chatbot service unreachable: {}", e.getMessage());
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        return objectMapper.convertValue(node, LinkedHashMap.class);
    }

    private JsonNode fallback(String reason) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("status", "FALLBACK");
        node.putNull("route");
        node.put("answer", FALLBACK_ANSWER);
        node.putArray("claims");
        node.putArray("citations");
        node.putArray("legal_references");
        node.put("verified", false);
        node.put("disclaimer", "");
        node.put("reason", reason);
        return node;
    }
}
