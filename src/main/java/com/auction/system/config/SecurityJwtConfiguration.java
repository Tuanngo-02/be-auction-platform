package com.auction.system.config;

import static com.auction.system.security.SecurityUtils.JWT_ALGORITHM;
import static com.auction.system.security.SecurityUtils.USER_ID_CLAIM;

import com.auction.system.management.SecurityMetersService;
import com.auction.system.service.TokenRevocationService;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration
public class SecurityJwtConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(SecurityJwtConfiguration.class);

    @Value("${jhipster.security.authentication.jwt.base64-secret}")
    private String jwtKey;

    @Bean
    public JwtDecoder jwtDecoder(SecurityMetersService metersService, ObjectProvider<TokenRevocationService> revocationServiceProvider) {
        NimbusJwtDecoder jwtDecoder = NimbusJwtDecoder.withSecretKey(getSecretKey()).macAlgorithm(JWT_ALGORITHM).build();
        return token -> {
            Jwt jwt;
            try {
                jwt = jwtDecoder.decode(token);
            } catch (Exception e) {
                if (e.getMessage().contains("Invalid signature")) {
                    metersService.trackTokenInvalidSignature();
                } else if (e.getMessage().contains("Jwt expired at")) {
                    metersService.trackTokenExpired();
                } else if (
                    e.getMessage().contains("Invalid JWT serialization") ||
                    e.getMessage().contains("Malformed token") ||
                    e.getMessage().contains("Invalid unsecured/JWS/JWE")
                ) {
                    metersService.trackTokenMalformed();
                } else {
                    LOG.error("Unknown JWT error {}", e.getMessage());
                }
                throw e;
            }
            // Từ chối token cấp trước lần đổi/đặt lại mật khẩu hoặc khóa tài khoản gần nhất
            TokenRevocationService revocationService = revocationServiceProvider.getIfAvailable();
            if (revocationService != null && revocationService.isRevoked(extractUserId(jwt), jwt.getIssuedAt())) {
                throw new BadJwtException("Token đã bị thu hồi");
            }
            return jwt;
        };
    }

    private static Long extractUserId(Jwt jwt) {
        Object claim = jwt.getClaims().get(USER_ID_CLAIM);
        if (claim instanceof Number number) {
            return number.longValue();
        }
        if (claim instanceof String text) {
            try {
                return Long.valueOf(text);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    @Bean
    public JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableSecret<>(getSecretKey()));
    }

    private SecretKey getSecretKey() {
        // Bỏ mọi khoảng trắng/xuống dòng (CRLF khi khóa sinh trên Windows hoặc dán thành nhiều dòng)
        byte[] keyBytes = Base64.from(jwtKey.replaceAll("\\s", "")).decode();
        return new SecretKeySpec(keyBytes, 0, keyBytes.length, JWT_ALGORITHM.getName());
    }
}
