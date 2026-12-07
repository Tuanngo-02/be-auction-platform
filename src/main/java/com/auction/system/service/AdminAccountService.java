package com.auction.system.service;

import com.auction.system.domain.Authority;
import com.auction.system.domain.LoginSession;
import com.auction.system.domain.User;
import com.auction.system.repository.AuthorityRepository;
import com.auction.system.repository.LoginSessionRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PageResponseDTO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import java.security.SecureRandom;
import java.util.*;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

/**
 * Quản lý tài khoản của Super Admin: tạo tài khoản cho mọi role (trừ Super Admin), gửi liên kết kích hoạt để người được
 * tạo tự đặt mật khẩu, tra cứu và khóa/mở khóa tài khoản.
 * <p>
 * Tài khoản mới ở trạng thái chưa kích hoạt ({@code activated = false}) với mật khẩu ngẫu nhiên không ai biết, nên không
 * đăng nhập được cho tới khi người dùng mở liên kết {@code /admin/activate?token=...} (dùng chung luồng kích hoạt của
 * {@link AdminAuthService}, hiệu lực 24 giờ) và đặt mật khẩu.
 */
@Service
@Transactional
public class AdminAccountService {

    private static final String ENTITY_NAME = "adminAccount";

    /** Các role Super Admin được phép cấp khi tạo tài khoản. */
    public static final List<String> ASSIGNABLE_ROLES = List.of(
        AuthoritiesConstants.SYSTEM_ADMIN,
        AuthoritiesConstants.AUCTION_ADMIN,
        AuthoritiesConstants.FINANCE_ADMIN,
        AuthoritiesConstants.SUPPORT_ADMIN,
        AuthoritiesConstants.SELLER,
        AuthoritiesConstants.BIDDER
    );

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_LOCKED = "LOCKED";

    private static final Set<String> LOCKED_STATUSES = Set.of("LOCKED", "SUSPENDED");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final AuthorityRepository authorityRepository;
    private final LoginSessionRepository sessionRepository;
    private final AdminAuthService adminAuthService;
    private final MailService mailService;
    private final PasswordEncoder passwordEncoder;
    private final CacheManager cacheManager;
    private final TokenRevocationService tokenRevocationService;
    private final String frontendUrl;
    private final String mailUsername;

    @PersistenceContext
    private EntityManager entityManager;

    public AdminAccountService(
        UserRepository userRepository,
        AuthorityRepository authorityRepository,
        LoginSessionRepository sessionRepository,
        AdminAuthService adminAuthService,
        MailService mailService,
        PasswordEncoder passwordEncoder,
        CacheManager cacheManager,
        TokenRevocationService tokenRevocationService,
        @Value("${FRONTEND_URL:http://localhost:3000}") String frontendUrl,
        @Value("${spring.mail.username:}") String mailUsername
    ) {
        this.userRepository = userRepository;
        this.authorityRepository = authorityRepository;
        this.sessionRepository = sessionRepository;
        this.adminAuthService = adminAuthService;
        this.mailService = mailService;
        this.passwordEncoder = passwordEncoder;
        this.cacheManager = cacheManager;
        this.tokenRevocationService = tokenRevocationService;
        this.frontendUrl = StringUtils.removeEnd(StringUtils.defaultIfBlank(frontendUrl, "http://localhost:3000").trim(), "/");
        this.mailUsername = StringUtils.trimToEmpty(mailUsername);
    }

    public record CreateAccountRequest(String fullName, String email, String phone, String role, Boolean sendEmail) {}

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponseDTO<Map<String, Object>> listAccounts(String keyword, String role, String status, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);

        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        Map<String, Object> params = new HashMap<>();
        String kw = StringUtils.trimToNull(keyword);
        if (kw != null) {
            where.append(
                " AND (LOWER(u.login) LIKE :kw OR LOWER(u.email) LIKE :kw OR LOWER(COALESCE(u.fullName, '')) LIKE :kw" +
                    " OR COALESCE(u.phone, '') LIKE :kw)"
            );
            params.put("kw", "%" + kw.toLowerCase(Locale.ROOT) + "%");
        }
        String roleFilter = StringUtils.trimToNull(role);
        if (roleFilter != null) {
            where.append(" AND EXISTS (SELECT 1 FROM User u2 JOIN u2.authorities a WHERE u2 = u AND a.name = :role)");
            params.put("role", normalizeRole(roleFilter));
        }
        String statusFilter = StringUtils.upperCase(StringUtils.trimToNull(status));
        if (STATUS_PENDING.equals(statusFilter)) {
            where.append(" AND u.activated = false");
        } else if (STATUS_ACTIVE.equals(statusFilter)) {
            where.append(" AND u.activated = true AND UPPER(COALESCE(u.accountStatus, 'ACTIVE')) NOT IN :locked");
            params.put("locked", LOCKED_STATUSES);
        } else if (STATUS_LOCKED.equals(statusFilter)) {
            where.append(" AND UPPER(COALESCE(u.accountStatus, 'ACTIVE')) IN :locked");
            params.put("locked", LOCKED_STATUSES);
        }

        TypedQuery<Long> countQuery = entityManager.createQuery("SELECT COUNT(u) FROM User u" + where, Long.class);
        TypedQuery<User> listQuery = entityManager.createQuery("SELECT u FROM User u" + where + " ORDER BY u.id DESC", User.class);
        params.forEach((k, v) -> {
            countQuery.setParameter(k, v);
            listQuery.setParameter(k, v);
        });
        long total = countQuery.getSingleResult();
        List<Map<String, Object>> items = listQuery
            .setFirstResult(safePage * safeSize)
            .setMaxResults(safeSize)
            .getResultList()
            .stream()
            .map(this::toView)
            .toList();
        return new PageResponseDTO<>(items, total, safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRoleSummary() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("assignableRoles", ASSIGNABLE_ROLES);
        data.put("mailConfigured", !mailUsername.isEmpty());
        return data;
    }

    // ------------------------------------------------------------------ commands

    public Map<String, Object> createAccount(CreateAccountRequest req) {
        if (req == null) {
            throw bad("Thiếu thông tin tài khoản", "invalidrequest");
        }
        String fullName = StringUtils.normalizeSpace(StringUtils.trimToEmpty(req.fullName()));
        String email = StringUtils.trimToEmpty(req.email()).toLowerCase(Locale.ROOT);
        String phone = StringUtils.trimToNull(req.phone());
        String role = normalizeRole(req.role());

        if (fullName.length() < 2 || fullName.length() > 100) {
            throw bad("Họ tên phải từ 2 đến 100 ký tự", "invalidfullname");
        }
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$") || email.length() > 100) {
            throw bad("Email không hợp lệ", "invalidemail");
        }
        if (phone != null && !phone.matches("^0\\d{9,10}$")) {
            throw bad("Số điện thoại không hợp lệ (10–11 số, bắt đầu bằng 0)", "invalidphone");
        }
        if (!ASSIGNABLE_ROLES.contains(role)) {
            throw bad("Vai trò không hợp lệ hoặc không được phép cấp", "invalidrole");
        }
        if (userRepository.findOneByLogin(email).isPresent() || userRepository.findOneByEmailIgnoreCase(email).isPresent()) {
            throw bad("Email đã được sử dụng", "emailexists");
        }
        if (phone != null && userRepository.findOneByPhone(phone).isPresent()) {
            throw bad("Số điện thoại đã được sử dụng", "phoneexists");
        }

        User user = new User();
        user.setLogin(email);
        user.setEmail(email);
        user.setFullName(fullName);
        String[] parts = fullName.split(" ", 2);
        user.setFirstName(parts[0]);
        user.setLastName(parts.length > 1 ? parts[1] : "");
        user.setPhone(phone);
        user.setPassword(passwordEncoder.encode(randomSecret()));
        user.setActivated(false);
        user.setEmailVerified(false);
        user.setAccountStatus("ACTIVE");
        user.setSellerVerificationStatus("UNVERIFIED");
        user.setReputation("5.0");
        user.setLangKey("vi");

        Set<Authority> authorities = new HashSet<>();
        authorities.add(authority(role));
        if (AuthoritiesConstants.SELLER.equals(role)) {
            // Tài khoản người bán do quản trị viên cấp cũng có quyền tham gia đấu giá.
            authorities.add(authority(AuthoritiesConstants.BIDDER));
        }
        user.setAuthorities(authorities);
        user = userRepository.saveAndFlush(user);
        evictUserCaches(user);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("account", toView(user));
        data.putAll(issueActivation(user, !Boolean.FALSE.equals(req.sendEmail())));
        return data;
    }

    /** Cấp lại liên kết kích hoạt (liên kết cũ vẫn dùng được tới khi hết hạn). Chỉ cho tài khoản chưa kích hoạt. */
    public Map<String, Object> resendActivation(Long userId, Boolean sendEmail) {
        User user = findUser(userId);
        if (user.isActivated()) {
            throw bad("Tài khoản đã được kích hoạt", "alreadyactivated");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("account", toView(user));
        data.putAll(issueActivation(user, !Boolean.FALSE.equals(sendEmail)));
        return data;
    }

    /** Khóa ({@code LOCKED}) hoặc mở khóa ({@code ACTIVE}) tài khoản. Khóa thì thu hồi mọi phiên đăng nhập. */
    public Map<String, Object> updateStatus(Long userId, String status) {
        String target = StringUtils.upperCase(StringUtils.trimToEmpty(status));
        if (!STATUS_LOCKED.equals(target) && !STATUS_ACTIVE.equals(target)) {
            throw bad("Trạng thái chỉ được là LOCKED hoặc ACTIVE", "invalidstatus");
        }
        User user = findUser(userId);
        String currentLogin = SecurityUtils.getCurrentUserLogin().orElse(null);
        if (user.getLogin().equalsIgnoreCase(currentLogin)) {
            throw bad("Không thể tự khóa hoặc mở khóa tài khoản của chính mình", "selfupdate");
        }
        if (hasRole(user, AuthoritiesConstants.SUPER_ADMIN)) {
            throw bad("Không thể thay đổi trạng thái tài khoản Super Admin", "superadmin");
        }
        user.setAccountStatus(target);
        userRepository.save(user);
        if (STATUS_LOCKED.equals(target)) {
            List<LoginSession> sessions = sessionRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
            sessionRepository.deleteAll(sessions);
            // Vô hiệu hóa luôn các access token (JWT) đang còn hạn của tài khoản bị khóa
            tokenRevocationService.revokeAllTokens(user.getId());
        }
        evictUserCaches(user);
        return toView(user);
    }

    // ------------------------------------------------------------------ helpers

    private Map<String, Object> issueActivation(User user, boolean sendEmail) {
        String token = adminAuthService.createActivationToken(user.getId());
        String link = frontendUrl + "/admin/activate?token=" + token;
        boolean emailSent = false;
        if (sendEmail && !mailUsername.isEmpty() && user.getEmail() != null) {
            mailService.sendEmail(user.getEmail(), "[AuctionHub] Kích hoạt tài khoản của bạn", activationEmail(user, link), false, true);
            emailSent = true;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("activationLink", link);
        data.put("activationExpiresInHours", 24);
        data.put("emailSent", emailSent);
        return data;
    }

    private static String activationEmail(User user, String link) {
        String name = HtmlUtils.htmlEscape(StringUtils.defaultIfBlank(user.getFullName(), user.getEmail()));
        String safeLink = HtmlUtils.htmlEscape(link);
        return (
            "<p>Xin chào " +
            name +
            ",</p>" +
            "<p>Quản trị viên AuctionHub đã tạo tài khoản cho bạn với email <b>" +
            HtmlUtils.htmlEscape(user.getEmail()) +
            "</b>.</p>" +
            "<p>Vui lòng mở liên kết dưới đây để đặt mật khẩu và kích hoạt tài khoản (hiệu lực 24 giờ):</p>" +
            "<p><a href=\"" +
            safeLink +
            "\">" +
            safeLink +
            "</a></p>" +
            "<p>Nếu bạn không yêu cầu tài khoản này, hãy bỏ qua email.</p>"
        );
    }

    private Map<String, Object> toView(User user) {
        List<String> roles = user.getAuthorities().stream().map(Authority::getName).sorted().toList();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", user.getId());
        view.put("login", user.getLogin());
        view.put("email", user.getEmail());
        view.put("fullName", user.getFullName());
        view.put("phone", user.getPhone());
        view.put("roles", roles);
        view.put("status", statusOf(user));
        view.put("accountStatus", user.getAccountStatus());
        view.put("activated", user.isActivated());
        view.put("createdBy", user.getCreatedBy());
        view.put("createdDate", user.getCreatedDate());
        return view;
    }

    private static String statusOf(User user) {
        if (user.getAccountStatus() != null && LOCKED_STATUSES.contains(user.getAccountStatus().toUpperCase(Locale.ROOT))) {
            return STATUS_LOCKED;
        }
        return user.isActivated() ? STATUS_ACTIVE : STATUS_PENDING;
    }

    private static boolean hasRole(User user, String role) {
        return user
            .getAuthorities()
            .stream()
            .anyMatch(a -> role.equals(a.getName()));
    }

    private static String normalizeRole(String role) {
        String r = StringUtils.upperCase(StringUtils.trimToEmpty(role));
        return r.isEmpty() || r.startsWith("ROLE_") ? r : "ROLE_" + r;
    }

    private Authority authority(String name) {
        return authorityRepository.findById(name).orElseThrow(() -> bad("Vai trò không tồn tại: " + name, "invalidrole"));
    }

    private User findUser(Long userId) {
        return userRepository.findById(userId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản"));
    }

    private void evictUserCaches(User user) {
        evict(UserRepository.USERS_BY_LOGIN_CACHE, user.getLogin());
        evict(UserRepository.USERS_BY_EMAIL_CACHE, user.getEmail());
    }

    private void evict(String cacheName, String key) {
        if (cacheManager == null || key == null) {
            return;
        }
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evictIfPresent(key);
        }
    }

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static BadRequestServiceException bad(String message, String key) {
        return new BadRequestServiceException(message, ENTITY_NAME, key);
    }
}
