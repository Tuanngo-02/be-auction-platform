package com.auction.system.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.auction.system.domain.User;
import com.auction.system.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class DefaultAccountHardenerTest {

    private static final String STRONG_PASSWORD = "Str0ng-Prod-Passw0rd";

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private UserRepository userRepository;
    private ConcurrentMapCacheManager cacheManager;
    private User admin;
    private User user;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        cacheManager = new ConcurrentMapCacheManager(UserRepository.USERS_BY_LOGIN_CACHE, UserRepository.USERS_BY_EMAIL_CACHE);
        admin = account(1L, "admin", "admin@localhost", "admin");
        user = account(2L, "user", "user@localhost", "user");
        when(userRepository.findOneByLogin("admin")).thenReturn(Optional.of(admin));
        when(userRepository.findOneByLogin("user")).thenReturn(Optional.of(user));
        when(userRepository.findOneByEmailIgnoreCase(any())).thenReturn(Optional.empty());
    }

    private User account(Long id, String login, String email, String rawPassword) {
        User u = new User();
        u.setId(id);
        u.setLogin(login);
        u.setEmail(email);
        u.setPassword(encoder.encode(rawPassword));
        u.setActivated(true);
        u.setAccountStatus("ACTIVE");
        return u;
    }

    private DefaultAccountHardener hardener(String email, String password) {
        return new DefaultAccountHardener(userRepository, encoder, cacheManager, email, password);
    }

    @Test
    void configuresAdminFromEnvironment() {
        cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE).put("admin", admin);

        hardener(" Owner@Example.com ", STRONG_PASSWORD).run(null);

        assertThat(admin.getEmail()).isEqualTo("owner@example.com");
        assertThat(encoder.matches(STRONG_PASSWORD, admin.getPassword())).isTrue();
        assertThat(admin.isActivated()).isTrue();
        assertThat(admin.getAccountStatus()).isEqualTo("ACTIVE");
        assertThat(cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE).get("admin")).isNull();
        verify(userRepository).save(admin);
    }

    @Test
    void locksAdminWhenEnvironmentMissing() {
        hardener("", "").run(null);

        assertThat(encoder.matches("admin", admin.getPassword())).isFalse();
        assertThat(admin.isActivated()).isFalse();
        assertThat(admin.getAccountStatus()).isEqualTo("LOCKED");
        assertThat(admin.getEmail()).isEqualTo("admin@localhost");
    }

    @Test
    void alwaysLocksDefaultUser() {
        hardener("owner@example.com", STRONG_PASSWORD).run(null);

        assertThat(encoder.matches("user", user.getPassword())).isFalse();
        assertThat(user.isActivated()).isFalse();
        assertThat(user.getAccountStatus()).isEqualTo("LOCKED");
    }

    @Test
    void leavesAccountsWithChangedPasswordsAlone() {
        admin.setPassword(encoder.encode("already-changed-password"));
        user.setPassword(encoder.encode("another-changed-password"));

        hardener("owner@example.com", STRONG_PASSWORD).run(null);

        assertThat(admin.getEmail()).isEqualTo("admin@localhost");
        assertThat(admin.isActivated()).isTrue();
        assertThat(user.isActivated()).isTrue();
        verify(userRepository, never()).save(any());
    }

    @Test
    void rejectsShortPassword() {
        assertThatThrownBy(() -> hardener("owner@example.com", "short").run(null))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("SUPER_ADMIN_PASSWORD");
    }

    @Test
    void rejectsOnlyOneSettingProvided() {
        assertThatThrownBy(() -> hardener("owner@example.com", "").run(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsInvalidEmail() {
        assertThatThrownBy(() -> hardener("not-an-email", STRONG_PASSWORD).run(null))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("SUPER_ADMIN_EMAIL");
    }

    @Test
    void rejectsEmailOwnedByAnotherAccount() {
        when(userRepository.findOneByEmailIgnoreCase("taken@example.com")).thenReturn(
            Optional.of(account(9L, "x", "taken@example.com", "x"))
        );

        assertThatThrownBy(() -> hardener("taken@example.com", STRONG_PASSWORD).run(null))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("tài khoản khác");
    }
}
