package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Xác minh token Cloudflare Turnstile cho các API công khai dễ bị bot lạm dụng
 * (đăng nhập, đăng ký, gửi OTP quên mật khẩu).
 * <p>
 * FE gửi token trong header {@value #HEADER}; BE gọi {@code siteverify} của Cloudflare bằng secret key.
 * Tắt mặc định ({@code application.captcha.enabled=false}): khi tắt, mọi request đều được cho qua.
 * Khi Cloudflare không phản hồi: từ chối (fail-closed), trừ khi bật {@code fail-open}.
 */
@Service
public class CaptchaVerifier {

    public static final String HEADER = "X-Captcha-Token";
    private static final String ENTITY_NAME = "captcha";
    private static final Logger LOG = LoggerFactory.getLogger(CaptchaVerifier.class);

    private final ApplicationProperties.Captcha props;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public CaptchaVerifier(ApplicationProperties applicationProperties) {
        this(applicationProperties.getCaptcha(), null);
    }

    CaptchaVerifier(ApplicationProperties.Captcha props, HttpClient httpClient) {
        this.props = props;
        this.httpClient =
            httpClient != null
                ? httpClient
                : HttpClient.newBuilder()
                      .connectTimeout(Duration.ofMillis(Math.max(500L, props.getTimeoutMs())))
                      .build();
    }

    public boolean isEnabled() {
        return props.isEnabled();
    }

    /** Ném {@link BadRequestServiceException} nếu token thiếu / không hợp lệ (khi captcha đang bật). */
    public void verify(String token) {
        if (!props.isEnabled()) {
            return;
        }
        if (StringUtils.isBlank(token)) {
            throw new BadRequestServiceException("Vui lòng xác minh bạn không phải robot", ENTITY_NAME, "captcharequired");
        }
        if (StringUtils.isBlank(props.getSecretKey())) {
            LOG.error("Captcha đang bật nhưng chưa cấu hình application.captcha.secret-key");
            unavailable("missing secret key");
            return;
        }

        String form =
            "secret=" +
            URLEncoder.encode(props.getSecretKey(), StandardCharsets.UTF_8) +
            "&response=" +
            URLEncoder.encode(StringUtils.abbreviate(token.trim(), 2048), StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(props.getVerifyUrl()))
            .timeout(Duration.ofMillis(Math.max(500L, props.getTimeoutMs())))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();

        JsonNode body;
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                unavailable("HTTP " + response.statusCode());
                return;
            }
            body = objectMapper.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            unavailable("interrupted");
            return;
        } catch (Exception e) {
            unavailable(e.getClass().getSimpleName() + ": " + e.getMessage());
            return;
        }

        if (!body.path("success").asBoolean(false)) {
            LOG.debug("Captcha bị từ chối: {}", body.path("error-codes"));
            throw new BadRequestServiceException("Xác minh captcha không hợp lệ, vui lòng thử lại", ENTITY_NAME, "captchainvalid");
        }
    }

    private void unavailable(String reason) {
        if (props.isFailOpen()) {
            LOG.warn("Không xác minh được captcha ({}), fail-open nên vẫn cho qua", reason);
            return;
        }
        LOG.warn("Không xác minh được captcha ({}), từ chối request", reason);
        throw new BadRequestServiceException(
            "Không kiểm tra được captcha lúc này, vui lòng thử lại sau",
            ENTITY_NAME,
            "captchaunavailable"
        );
    }
}
