package com.auction.system.config;

import java.util.Base64;
import java.util.Properties;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tech.jhipster.config.JHipsterConstants;

/**
 * Chặn khởi động ở profile prod nếu khóa ký JWT bị thiếu, quá ngắn, hoặc trùng khóa mẫu công khai trong
 * {@code application-secret-samples.yml}. Ai có khóa mẫu đều có thể tự ký token mang quyền SUPER_ADMIN.
 * <p>
 * Khóa thật cấp qua biến môi trường {@code JHIPSTER_SECURITY_AUTHENTICATION_JWT_BASE64_SECRET} (file {@code .env}
 * khi chạy {@code docker run --env-file .env}); Spring ánh xạ nó vào {@code jhipster.security.authentication.jwt.base64-secret},
 * được {@link SecurityJwtConfiguration} dùng để ký/kiểm tra token. Tạo khóa: {@code openssl rand -base64 64}.
 */
@Component
@Profile(JHipsterConstants.SPRING_PROFILE_PRODUCTION)
public class JwtSecretValidator implements InitializingBean {

    /** File chứa khóa mẫu (chỉ dùng cho dev/CI); đọc lúc chạy để so sánh, không chép khóa vào mã nguồn. */
    private static final String SAMPLE_SECRETS_FILE = "config/application-secret-samples.yml";
    private static final String SECRET_PROPERTY = "jhipster.security.authentication.jwt.base64-secret";

    /** HS512 cần khóa tối thiểu 512 bit. */
    private static final int MIN_KEY_BYTES = 64;

    private final String base64Secret;

    public JwtSecretValidator(@Value("${jhipster.security.authentication.jwt.base64-secret:}") String base64Secret) {
        // Bỏ mọi khoảng trắng/xuống dòng, giống SecurityJwtConfiguration khi giải mã khóa
        this.base64Secret = base64Secret == null ? "" : base64Secret.replaceAll("\\s", "");
    }

    @Override
    public void afterPropertiesSet() {
        if (base64Secret.isEmpty()) {
            throw new IllegalStateException(
                "Thiếu khóa ký JWT: đặt biến môi trường JHIPSTER_SECURITY_AUTHENTICATION_JWT_BASE64_SECRET (openssl rand -base64 64)"
            );
        }
        String sample = loadSampleSecret();
        if (sample != null && base64Secret.equals(sample.replaceAll("\\s", ""))) {
            throw new IllegalStateException(
                "Đang dùng khóa JWT mẫu công khai của JHipster (profile secret-samples) ở môi trường prod; hãy cấp khóa riêng"
            );
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64Secret);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Khóa ký JWT không phải chuỗi Base64 hợp lệ", e);
        }
        if (key.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("Khóa ký JWT quá ngắn: cần tối thiểu " + MIN_KEY_BYTES + " byte cho HS512");
        }
    }

    private static String loadSampleSecret() {
        ClassPathResource resource = new ClassPathResource(SAMPLE_SECRETS_FILE);
        if (!resource.exists()) {
            return null;
        }
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(resource);
        Properties props = yaml.getObject();
        return props == null ? null : props.getProperty(SECRET_PROPERTY);
    }
}
