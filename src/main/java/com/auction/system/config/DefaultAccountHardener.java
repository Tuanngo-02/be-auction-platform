package com.auction.system.config;

import com.auction.system.domain.User;
import com.auction.system.repository.UserRepository;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tech.jhipster.config.JHipsterConstants;

/**
 * Vô hiệu các tài khoản mặc định của JHipster ở profile prod.
 * <p>
 * Changelog gốc ({@code user.csv}) nạp ở mọi môi trường 2 tài khoản {@code admin/admin} (được nâng thành SUPER_ADMIN)
 * và {@code user/user}. Khi khởi động prod, nếu tài khoản vẫn còn mật khẩu mặc định:
 * <ul>
 *     <li>{@code admin}: nếu có {@code SUPER_ADMIN_EMAIL} + {@code SUPER_ADMIN_PASSWORD} thì đổi sang email/mật khẩu đó
 *     (đăng nhập bằng email này); nếu không có thì khóa tài khoản.</li>
 *     <li>{@code user}: luôn khóa.</li>
 * </ul>
 * Sau khi mật khẩu đã khác mặc định, lớp này không đụng vào nữa (đổi mật khẩu sau đó trong ứng dụng như bình thường).
 */
@Component
@Profile(JHipsterConstants.SPRING_PROFILE_PRODUCTION)
public class DefaultAccountHardener implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultAccountHardener.class);

    static final String ADMIN_LOGIN = "admin";
    static final String USER_LOGIN = "user";
    static final int MIN_PASSWORD_LENGTH = 12;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final CacheManager cacheManager;
    private final String superAdminEmail;
    private final String superAdminPassword;

    public DefaultAccountHardener(
        UserRepository userRepository,
        PasswordEncoder passwordEncoder,
        CacheManager cacheManager,
        @Value("${SUPER_ADMIN_EMAIL:}") String superAdminEmail,
        @Value("${SUPER_ADMIN_PASSWORD:}") String superAdminPassword
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.cacheManager = cacheManager;
        this.superAdminEmail = superAdminEmail == null ? "" : superAdminEmail.trim().toLowerCase(Locale.ROOT);
        this.superAdminPassword = superAdminPassword == null ? "" : superAdminPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        userRepository
            .findOneByLogin(USER_LOGIN)
            .filter(user -> hasDefaultPassword(user, USER_LOGIN))
            .ifPresent(user -> {
                lock(user);
                LOG.warn("Đã khóa tài khoản mặc định '{}' (mật khẩu mặc định của JHipster)", USER_LOGIN);
            });

        userRepository
            .findOneByLogin(ADMIN_LOGIN)
            .filter(user -> hasDefaultPassword(user, ADMIN_LOGIN))
            .ifPresent(this::secureAdmin);
    }

    private void secureAdmin(User admin) {
        if (superAdminEmail.isEmpty() && superAdminPassword.isEmpty()) {
            lock(admin);
            LOG.warn(
                "Đã khóa tài khoản '{}' vì còn mật khẩu mặc định. Đặt SUPER_ADMIN_EMAIL và SUPER_ADMIN_PASSWORD rồi khởi động lại để dùng tài khoản này",
                ADMIN_LOGIN
            );
            return;
        }
        validateSuperAdminSettings(admin);

        String oldEmail = admin.getEmail();
        admin.setEmail(superAdminEmail);
        admin.setPassword(passwordEncoder.encode(superAdminPassword));
        admin.setActivated(true);
        admin.setAccountStatus("ACTIVE");
        admin.setLastModifiedBy("system");
        userRepository.save(admin);
        evictCaches(admin.getLogin(), oldEmail, superAdminEmail);
        LOG.info("Đã cấu hình tài khoản Super Admin '{}' từ SUPER_ADMIN_EMAIL/SUPER_ADMIN_PASSWORD", superAdminEmail);
    }

    private void validateSuperAdminSettings(User admin) {
        if (superAdminEmail.isEmpty() || superAdminPassword.isEmpty()) {
            throw new IllegalStateException("Cần đặt cả SUPER_ADMIN_EMAIL và SUPER_ADMIN_PASSWORD");
        }
        if (!superAdminEmail.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || superAdminEmail.length() > 254) {
            throw new IllegalStateException("SUPER_ADMIN_EMAIL không phải email hợp lệ");
        }
        if (superAdminPassword.length() < MIN_PASSWORD_LENGTH || superAdminPassword.length() > 100) {
            throw new IllegalStateException("SUPER_ADMIN_PASSWORD phải từ " + MIN_PASSWORD_LENGTH + " đến 100 ký tự");
        }
        Optional<User> owner = userRepository.findOneByEmailIgnoreCase(superAdminEmail);
        if (owner.isPresent() && !Objects.equals(owner.orElseThrow().getId(), admin.getId())) {
            throw new IllegalStateException("SUPER_ADMIN_EMAIL đã được tài khoản khác sử dụng");
        }
    }

    private boolean hasDefaultPassword(User user, String defaultPassword) {
        return user.getPassword() != null && passwordEncoder.matches(defaultPassword, user.getPassword());
    }

    private void lock(User user) {
        // Mật khẩu ngẫu nhiên không ai biết + khóa, để tài khoản không thể đăng nhập hay kích hoạt lại
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setActivated(false);
        user.setAccountStatus("LOCKED");
        user.setLastModifiedBy("system");
        userRepository.save(user);
        evictCaches(user.getLogin(), user.getEmail(), null);
    }

    private void evictCaches(String login, String oldEmail, String newEmail) {
        // Cache người dùng nằm trong Redis nên còn tồn tại qua các lần khởi động lại
        Cache byLogin = cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE);
        if (byLogin != null && login != null) {
            byLogin.evictIfPresent(login);
        }
        Cache byEmail = cacheManager.getCache(UserRepository.USERS_BY_EMAIL_CACHE);
        if (byEmail != null) {
            if (oldEmail != null) {
                byEmail.evictIfPresent(oldEmail);
            }
            if (newEmail != null) {
                byEmail.evictIfPresent(newEmail);
            }
        }
    }
}
