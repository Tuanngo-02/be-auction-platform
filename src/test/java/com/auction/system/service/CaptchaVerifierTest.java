package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.auction.system.config.ApplicationProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Dùng một HTTP server cục bộ giả lập siteverify của Cloudflare. */
class CaptchaVerifierTest {

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseJson = "{\"success\":true}";
    private volatile long delayMs = 0;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/siteverify", exchange -> {
            calls.incrementAndGet();
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private CaptchaVerifier verifier(boolean enabled, boolean failOpen) {
        ApplicationProperties.Captcha props = new ApplicationProperties.Captcha();
        props.setEnabled(enabled);
        props.setFailOpen(failOpen);
        props.setSecretKey("test-secret");
        props.setTimeoutMs(600);
        props.setVerifyUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/siteverify");
        return new CaptchaVerifier(props, null);
    }

    private static String errorKey(Throwable t) {
        return ((BadRequestServiceException) t).getErrorKey();
    }

    @Test
    void disabledSkipsVerification() {
        assertThatCode(() -> verifier(false, false).verify(null)).doesNotThrowAnyException();
        assertThat(calls).hasValue(0);
    }

    @Test
    void missingTokenIsRejectedWithoutCallingCloudflare() {
        assertThatThrownBy(() -> verifier(true, false).verify("  "))
            .isInstanceOf(BadRequestServiceException.class)
            .satisfies(t -> assertThat(errorKey(t)).isEqualTo("captcharequired"));
        assertThat(calls).hasValue(0);
    }

    @Test
    void validTokenPassesAndSendsSecretAndToken() {
        verifier(true, false).verify("tok en&1");
        assertThat(calls).hasValue(1);
        assertThat(lastBody.get()).isEqualTo("secret=test-secret&response=tok+en%261");
    }

    @Test
    void rejectedTokenThrowsCaptchaInvalid() {
        responseJson = "{\"success\":false,\"error-codes\":[\"invalid-input-response\"]}";
        assertThatThrownBy(() -> verifier(true, false).verify("bad")).satisfies(t -> assertThat(errorKey(t)).isEqualTo("captchainvalid"));
    }

    @Test
    void cloudflareErrorFailsClosedByDefault() {
        status = 500;
        assertThatThrownBy(() -> verifier(true, false).verify("tok")).satisfies(t ->
            assertThat(errorKey(t)).isEqualTo("captchaunavailable")
        );
    }

    @Test
    void timeoutFailsClosedByDefaultButPassesWhenFailOpen() {
        delayMs = 1500;
        assertThatThrownBy(() -> verifier(true, false).verify("tok")).satisfies(t ->
            assertThat(errorKey(t)).isEqualTo("captchaunavailable")
        );
        assertThatCode(() -> verifier(true, true).verify("tok")).doesNotThrowAnyException();
    }

    @Test
    void failOpenNeverAcceptsAnExplicitRejection() {
        responseJson = "{\"success\":false}";
        assertThatThrownBy(() -> verifier(true, true).verify("bad")).satisfies(t -> assertThat(errorKey(t)).isEqualTo("captchainvalid"));
    }
}
