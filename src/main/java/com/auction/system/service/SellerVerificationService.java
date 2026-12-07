package com.auction.system.service;

import com.auction.system.domain.Authority;
import com.auction.system.domain.User;
import com.auction.system.repository.AuthorityRepository;
import com.auction.system.repository.SellerVerificationImageRepository;
import com.auction.system.repository.SellerVerificationImageRepository.Image;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PageResponseDTO;
import com.auction.system.service.dto.SellerVerificationDTO;
import com.auction.system.service.dto.SellerVerificationReviewDTO.*;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
@Transactional
public class SellerVerificationService {

    private static final String PENDING = "PENDING";
    private static final Set<String> REVIEW_STATUSES = Set.of(PENDING, "VERIFIED", "REJECTED");
    private static final long MAX_IMAGE_SIZE = 5L * 1024 * 1024;

    private final UserRepository users;
    private final AuthorityRepository authorities;
    private final SellerVerificationImageRepository images;
    private final NotificationService notifications;
    private final CacheManager caches;
    private final JdbcClient jdbc;

    public SellerVerificationService(
        UserRepository users,
        AuthorityRepository authorities,
        SellerVerificationImageRepository images,
        NotificationService notifications,
        CacheManager caches,
        JdbcClient jdbc
    ) {
        this.users = users;
        this.authorities = authorities;
        this.images = images;
        this.notifications = notifications;
        this.caches = caches;
        this.jdbc = jdbc;
    }

    public Map<String, String> submit(SellerVerificationDTO request) {
        String front = imageUrl(request.getIdCardFrontUrl());
        String back = imageUrl(request.getIdCardBackUrl());
        User user = startSubmission(request.getIdCardNumber());
        images.delete(user.getId());
        user.setIdCardFrontUrl(front);
        user.setIdCardBackUrl(back);
        return Map.of("status", PENDING);
    }

    public Map<String, String> submit(String idCardNumber, MultipartFile front, MultipartFile back) {
        Image frontImage = readImage(front);
        Image backImage = readImage(back);
        User user = startSubmission(idCardNumber);
        user.setIdCardFrontUrl(null);
        user.setIdCardBackUrl(null);
        images.save(user.getId(), "front", frontImage);
        images.save(user.getId(), "back", backImage);
        return Map.of("status", PENDING);
    }

    private User startSubmission(String number) {
        if (!number.trim().matches("[0-9]{9}|[0-9]{12}")) {
            throw bad("Số CCCD/CMND phải có 9 hoặc 12 chữ số", "invalididcard");
        }
        User user = users.lockByLogin(currentLogin()).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
        if (!user.isActivated() || "LOCKED".equals(user.getAccountStatus()) || !user.getAuthorities().contains(new Authority().name(AuthoritiesConstants.BIDDER))) {
            throw new AccessDeniedException("Tài khoản không thể gửi hồ sơ xác minh người bán");
        }
        if (PENDING.equals(user.getSellerVerificationStatus()) || "VERIFIED".equals(user.getSellerVerificationStatus())) {
            throw bad("Hồ sơ đang chờ duyệt hoặc đã được xác minh", "verificationalreadyopen");
        }
        user.setIdCardNumber(number.trim());
        user.setSellerVerificationStatus(PENDING);
        user.setSellerVerificationReason(null);
        user.setSellerVerificationRevision(user.getSellerVerificationRevision() + 1);
        audit(user.getId(), "SUBMIT_SELLER_VERIFICATION");
        evictAfterCommit(user);
        return user;
    }

    @Transactional(readOnly = true)
    public PageResponseDTO<Summary> list(String status, int page, int size) {
        if (!REVIEW_STATUSES.contains(status)) {
            throw bad("Trạng thái hồ sơ không hợp lệ", "invalidverificationstatus");
        }
        var result = users.findBySellerVerificationStatusAndIdCardNumberIsNotNull(status, PageRequest.of(Math.max(0, page), Math.clamp(size, 1, 50), Sort.by("id").descending()));
        return new PageResponseDTO<>(result.map(SellerVerificationService::summary).getContent(), result.getTotalElements(), result.getNumber(), result.getSize());
    }

    @Transactional(readOnly = true)
    public Detail detail(Long id) {
        User user = users.findById(id).filter(u -> u.getIdCardNumber() != null && REVIEW_STATUSES.contains(Objects.toString(u.getSellerVerificationStatus(), "")))
            .orElseThrow(SellerVerificationService::notFound);
        return new Detail(summary(user), user.getSellerVerificationRevision(), user.getIdCardNumber(),
            user.getIdCardFrontUrl() == null && user.getIdCardBackUrl() == null, safeLegacyUrl(user.getIdCardFrontUrl()),
            safeLegacyUrl(user.getIdCardBackUrl()), user.getSellerVerificationReason());
    }

    @Transactional(readOnly = true)
    public Image image(Long id, long revision, String side) {
        return images.find(id, revision, side).orElseThrow(SellerVerificationService::notFound);
    }

    public Summary decide(Long id, Decision decision) {
        User user = users.lockById(id).orElseThrow(SellerVerificationService::notFound);
        if (!PENDING.equals(user.getSellerVerificationStatus()) || user.getSellerVerificationRevision() != decision.revision()) {
            throw bad("Hồ sơ đã thay đổi. Vui lòng tải lại trước khi xử lý", "staleverification");
        }
        var actor = users.findOneByLogin(currentLogin()).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
        String reason = decision.reason() == null ? "" : decision.reason().strip();
        boolean approved = decision.status() == DecisionStatus.VERIFIED;
        if (approved) {
            if (!user.isActivated() || "LOCKED".equals(user.getAccountStatus())) {
                throw bad("Tài khoản chưa kích hoạt hoặc đã bị khóa", "verificationaccountinactive");
            }
            user.getAuthorities().add(authorities.findById(AuthoritiesConstants.SELLER).orElseThrow());
        } else if (reason.isEmpty()) {
            throw bad("Vui lòng nhập lý do từ chối hồ sơ", "verificationreasonrequired");
        }
        String status = decision.status().name();
        user.setSellerVerificationStatus(status);
        user.setSellerVerificationReason(approved ? null : reason);
        audit(actor.getId(), "SELLER_VERIFICATION_" + status + ":" + id);
        notifications.notify(id, "SELLER_VERIFICATION", approved ? "Hồ sơ xác minh người bán đã được duyệt." : "Hồ sơ xác minh người bán bị từ chối: " + reason);
        evictAfterCommit(user);
        return summary(user);
    }

    private void audit(Long actor, String action) {
        jdbc.sql("INSERT INTO audit_log (actor_id, action, action_time) VALUES (:actor, :action, CURRENT_TIMESTAMP)")
            .param("actor", actor).param("action", action).update();
    }

    private void evictAfterCommit(User user) {
        String login = user.getLogin();
        String email = user.getEmail();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                Objects.requireNonNull(caches.getCache(UserRepository.USERS_BY_LOGIN_CACHE)).evictIfPresent(login);
                if (email != null) {
                    Objects.requireNonNull(caches.getCache(UserRepository.USERS_BY_EMAIL_CACHE)).evictIfPresent(email);
                }
            }
        });
    }

    private static Summary summary(User user) {
        return new Summary(user.getId(), user.getFullName() == null ? user.getLogin() : user.getFullName(), user.getEmail(), user.getSellerVerificationStatus());
    }

    private static String currentLogin() {
        return SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Chưa đăng nhập"));
    }

    private static String imageUrl(String value) {
        String url = safeLegacyUrl(value);
        if (url == null) {
            throw bad("Đường dẫn ảnh phải là URL HTTP hoặc HTTPS hợp lệ", "invalidverificationurl");
        }
        return url;
    }

    private static String safeLegacyUrl(String value) {
        if (value == null) return null;
        try {
            URI uri = URI.create(value.strip());
            return uri.getHost() != null && uri.getUserInfo() == null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                ? uri.toString() : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static Image readImage(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_IMAGE_SIZE) {
            throw bad("Mỗi ảnh phải có dung lượng từ 1 byte đến 5 MB", "invalidverificationimage");
        }
        try (var input = file.getInputStream(); var stream = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(stream);
            if (readers.hasNext()) {
                var reader = readers.next();
                try {
                    reader.setInput(stream);
                    String format = reader.getFormatName();
                    if (("JPEG".equalsIgnoreCase(format) || "PNG".equalsIgnoreCase(format)) &&
                        (long) reader.getWidth(0) * reader.getHeight(0) <= 16_000_000 && reader.read(0) != null) {
                        return new Image("JPEG".equalsIgnoreCase(format) ? "image/jpeg" : "image/png", file.getBytes());
                    }
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException ex) {
            throw bad("Không thể đọc ảnh CCCD/CMND", "invalidverificationimage");
        }
        throw bad("Ảnh CCCD/CMND phải là JPEG hoặc PNG hợp lệ, tối đa 16 megapixel", "invalidverificationimage");
    }

    private static BadRequestServiceException bad(String message, String key) {
        return new BadRequestServiceException(message, "sellerVerification", key);
    }

    private static ResourceNotFoundException notFound() {
        return new ResourceNotFoundException("Không tìm thấy hồ sơ hoặc ảnh xác minh");
    }
}
