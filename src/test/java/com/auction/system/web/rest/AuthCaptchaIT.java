package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.CaptchaVerifier;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * Captcha bật cho /api/auth/login, /register, /forgot-password/send-otp.
 * Một HTTP server cục bộ thay cho siteverify của Cloudflare: token "pass" hợp lệ, còn lại bị từ chối.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class AuthCaptchaIT {

    private static final HttpServer SITEVERIFY = startSiteverify();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    private static HttpServer startSiteverify() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/siteverify", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                boolean ok = body.contains("secret=it-secret") && body.contains("response=pass");
                byte[] bytes = ("{\"success\":" + ok + "}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void captchaProperties(DynamicPropertyRegistry registry) {
        registry.add("application.captcha.enabled", () -> "true");
        registry.add("application.captcha.secret-key", () -> "it-secret");
        registry.add("application.captcha.verify-url", () -> "http://127.0.0.1:" + SITEVERIFY.getAddress().getPort() + "/siteverify");
    }

    @AfterAll
    static void stopSiteverify() {
        SITEVERIFY.stop(0);
    }

    private static final String LOGIN = "{\"emailOrPhone\":\"admin\",\"password\":\"admin\"}";

    @Test
    void loginRequiresValidCaptcha() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(LOGIN))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.captcharequired"));

        mvc.perform(post("/api/auth/login").header(CaptchaVerifier.HEADER, "fake").contentType(MediaType.APPLICATION_JSON).content(LOGIN))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.captchainvalid"));

        mvc.perform(post("/api/auth/login").header(CaptchaVerifier.HEADER, "pass").contentType(MediaType.APPLICATION_JSON).content(LOGIN))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty());
    }

    @Test
    void registerWithoutCaptchaCreatesNoAccount() throws Exception {
        String body = """
        {"fullName":"Captcha Bot","email":"captcha-bot@example.com","phone":"0912345678",
         "password":"Password123!","confirmPassword":"Password123!","agreedToTerms":true}
        """;
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        assertThat(users.findOneByEmailIgnoreCase("captcha-bot@example.com")).isEmpty();
    }

    @Test
    void forgotPasswordOtpRequiresCaptcha() throws Exception {
        mvc.perform(
            post("/api/auth/forgot-password/send-otp").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"admin@localhost\"}")
        )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.captcharequired"));
    }
}
