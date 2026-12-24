package com.auction.system.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Số liệu về các dịch vụ AI, nhìn từ phía backend: thời gian chờ, lỗi, kết quả trả lời và token.
 * Chỉ ghi con số, không bao giờ ghi nội dung câu hỏi, câu trả lời hay mã người dùng.
 */
@Component
public class AiMetrics {

    public static final String CHATBOT = "chatbot";
    public static final String IMAGE_CHECK = "image-check";
    public static final String RECOMMEND = "recommend";

    static final String REQUESTS = "ai.client.requests";
    static final String CHATBOT_RESPONSES = "ai.chatbot.responses";
    static final String CHATBOT_TOKENS = "ai.chatbot.tokens";
    static final String IMAGE_RESULTS = "ai.image.results";

    private static final String OTHER = "OTHER";
    private static final List<String> OUTCOMES = List.of("success", "http_error", "timeout", "error");
    /** Khớp ResponseStatus của chatbot; giá trị lạ gộp vào OTHER để số chuỗi số liệu không tăng vô hạn. */
    private static final List<String> CHATBOT_STATUSES = List.of(
        "GROUNDED",
        "GENERAL_KNOWLEDGE",
        "ABSTAINED",
        "BLOCKED",
        "OUT_OF_SCOPE",
        "RATE_LIMITED",
        "FALLBACK",
        OTHER
    );

    private final MeterRegistry registry;

    @Autowired
    public AiMetrics(MeterRegistry registry) {
        this.registry = registry;
        // Đăng ký sẵn ở mức 0 để Prometheus thấy được cả lần đầu tiên của mỗi loại.
        for (String service : List.of(CHATBOT, IMAGE_CHECK, RECOMMEND)) {
            OUTCOMES.forEach(outcome -> requestTimer(service, outcome));
        }
        CHATBOT_STATUSES.forEach(this::chatbotResponses);
        List.of("input", "output").forEach(this::chatbotTokens);
        List.of("real", "needs_review", "ai_generated").forEach(this::imageResults);
    }

    /** Không ghi đi đâu cả, dùng khi tạo service bằng tay (ngoài Spring). */
    static AiMetrics noop() {
        return new AiMetrics(new CompositeMeterRegistry());
    }

    /** Gửi request tới một dịch vụ AI và đo thời gian chờ tới khi nhận đủ phản hồi. */
    HttpResponse<String> send(String service, HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        return send(service, client, request, true);
    }

    /**
     * Như {@link #send}, nhưng dùng cho lần hỏi thăm trước khi gọi thật (GET /health): chỉ ghi khi thất bại, để thấy được
     * dịch vụ đang sập mà không kéo lệch thời gian chờ của các lần gọi thật.
     */
    HttpResponse<String> sendHealthCheck(String service, HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        return send(service, client, request, false);
    }

    private HttpResponse<String> send(String service, HttpClient client, HttpRequest request, boolean recordSuccess)
        throws IOException, InterruptedException {
        long startedAt = System.nanoTime();
        String outcome = "error";
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            outcome = response.statusCode() >= 200 && response.statusCode() < 300 ? "success" : "http_error";
            return response;
        } catch (HttpTimeoutException e) {
            outcome = "timeout";
            throw e;
        } finally {
            if (recordSuccess || !"success".equals(outcome)) {
                requestTimer(service, outcome).record(Duration.ofNanos(System.nanoTime() - startedAt));
            }
        }
    }

    void recordChatbotResponse(String status, long inputTokens, long outputTokens) {
        chatbotResponses(CHATBOT_STATUSES.contains(status) ? status : OTHER).increment();
        chatbotTokens("input").increment(Math.max(0, inputTokens));
        chatbotTokens("output").increment(Math.max(0, outputTokens));
    }

    void recordImageResult(String result) {
        imageResults(result).increment();
    }

    private Timer requestTimer(String service, String outcome) {
        return Timer.builder(REQUESTS)
            .description("Calls from the backend to the AI services")
            .tag("service", service)
            .tag("outcome", outcome)
            .minimumExpectedValue(Duration.ofMillis(10))
            .maximumExpectedValue(Duration.ofSeconds(60))
            .register(registry);
    }

    private Counter chatbotResponses(String status) {
        return Counter.builder(CHATBOT_RESPONSES).description("Chatbot answers by status").tag("status", status).register(registry);
    }

    private Counter chatbotTokens(String type) {
        return Counter.builder(CHATBOT_TOKENS).description("LLM tokens used by the chatbot").tag("type", type).register(registry);
    }

    private Counter imageResults(String result) {
        return Counter.builder(IMAGE_RESULTS).description("AI image check results").tag("result", result).register(registry);
    }
}
