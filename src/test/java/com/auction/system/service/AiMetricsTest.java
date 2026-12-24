package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AiMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AiMetrics metrics = new AiMetrics(registry);
    private final HttpClient httpClient = mock(HttpClient.class);
    private final HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost/")).build();

    @Test
    void send_recordsOutcomePerService() throws Exception {
        respond(200, "{}");
        metrics.send(AiMetrics.RECOMMEND, httpClient, request);
        respond(503, "");
        metrics.send(AiMetrics.RECOMMEND, httpClient, request);
        doThrow(new HttpTimeoutException("slow")).when(httpClient).send(any(), any());
        assertThatThrownBy(() -> metrics.send(AiMetrics.IMAGE_CHECK, httpClient, request)).isInstanceOf(HttpTimeoutException.class);
        doThrow(new IOException("refused")).when(httpClient).send(any(), any());
        assertThatThrownBy(() -> metrics.send(AiMetrics.IMAGE_CHECK, httpClient, request)).hasMessage("refused");

        assertThat(calls(AiMetrics.RECOMMEND, "success")).isEqualTo(1);
        assertThat(calls(AiMetrics.RECOMMEND, "http_error")).isEqualTo(1);
        assertThat(calls(AiMetrics.IMAGE_CHECK, "timeout")).isEqualTo(1);
        assertThat(calls(AiMetrics.IMAGE_CHECK, "error")).isEqualTo(1);
        assertThat(calls(AiMetrics.CHATBOT, "success")).isZero();
    }

    @Test
    void healthCheck_isRecordedOnlyWhenItFails() throws Exception {
        respond(200, "{}");
        metrics.sendHealthCheck(AiMetrics.RECOMMEND, httpClient, request);
        assertThat(calls(AiMetrics.RECOMMEND, "success")).isZero();

        doThrow(new IOException("refused")).when(httpClient).send(any(), any());
        assertThatThrownBy(() -> metrics.sendHealthCheck(AiMetrics.RECOMMEND, httpClient, request)).isInstanceOf(IOException.class);
        assertThat(calls(AiMetrics.RECOMMEND, "error")).isEqualTo(1);
    }

    @Test
    void chatbot_recordsStatusAndTokens_andHidesUsageFromCaller() throws Exception {
        respond(200, "{\"status\":\"ABSTAINED\",\"answer\":\"x\",\"usage\":{\"input_tokens\":120,\"output_tokens\":30}}");

        Map<String, Object> answer = chatbot(true).ask("hi", null, null);

        assertThat(answer).containsEntry("status", "ABSTAINED").doesNotContainKey("usage");
        assertThat(responses("ABSTAINED")).isEqualTo(1);
        assertThat(tokens("input")).isEqualTo(120);
        assertThat(tokens("output")).isEqualTo(30);
    }

    @Test
    void chatbot_olderServiceWithoutUsage_andUnknownStatus_stillWork() throws Exception {
        respond(200, "{\"status\":\"SOMETHING_NEW\",\"answer\":\"x\"}");

        assertThat(chatbot(true).ask("hi", null, null)).containsEntry("status", "SOMETHING_NEW");

        assertThat(responses("OTHER")).isEqualTo(1);
        assertThat(tokens("input")).isZero();
    }

    @Test
    void chatbot_failureCountsAsFallback_butDisabledIsNotCounted() throws Exception {
        doThrow(new IOException("refused")).when(httpClient).send(any(), any());

        chatbot(false).ask("hi", null, null);
        assertThat(responses("FALLBACK")).isZero();

        assertThat(chatbot(true).ask("hi", null, null)).containsEntry("status", "FALLBACK");
        assertThat(responses("FALLBACK")).isEqualTo(1);
        assertThat(calls(AiMetrics.CHATBOT, "error")).isEqualTo(1);
    }

    private ChatbotClient chatbot(boolean enabled) {
        return new ChatbotClient(enabled, "http://localhost:8002", 1000, httpClient, null, metrics);
    }

    @SuppressWarnings("unchecked")
    private void respond(int status, String body) throws Exception {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        doReturn(response).when(httpClient).send(any(), any());
    }

    private long calls(String service, String outcome) {
        return registry.get(AiMetrics.REQUESTS).tags("service", service, "outcome", outcome).timer().count();
    }

    private double responses(String status) {
        return registry.get(AiMetrics.CHATBOT_RESPONSES).tag("status", status).counter().count();
    }

    private double tokens(String type) {
        return registry.get(AiMetrics.CHATBOT_TOKENS).tag("type", type).counter().count();
    }
}
