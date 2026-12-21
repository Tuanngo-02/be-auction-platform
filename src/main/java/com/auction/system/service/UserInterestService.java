package com.auction.system.service;

import com.auction.system.domain.User;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.UserInterestEmbeddingService.InterestsChangedEvent;
import com.auction.system.service.dto.InterestsDTO;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import org.apache.commons.lang3.StringUtils;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sở thích chọn lần đầu ("Bạn quan tâm gì?") và sửa lại trong trang hồ sơ.
 * Lưu vào cột {@code jhi_user.interests}; sau khi commit, vector sở thích được sinh nền.
 */
@Service
@Transactional
public class UserInterestService {

    public static final int MAX_KEYWORDS = 200;
    public static final int MAX_JSON_LENGTH = 500;
    private static final String ENTITY_NAME = "userInterests";

    private final UserRepository userRepository;
    private final CategoryRepository categoryRepository;
    private final PersonalConfigService personalConfigService;
    private final ApplicationEventPublisher eventPublisher;
    private final CacheManager cacheManager;
    private Clock clock = Clock.systemUTC();

    public UserInterestService(
        UserRepository userRepository,
        CategoryRepository categoryRepository,
        PersonalConfigService personalConfigService,
        ApplicationEventPublisher eventPublisher,
        CacheManager cacheManager
    ) {
        this.userRepository = userRepository;
        this.categoryRepository = categoryRepository;
        this.personalConfigService = personalConfigService;
        this.eventPublisher = eventPublisher;
        this.cacheManager = cacheManager;
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public InterestsDTO getMine() {
        return InterestsCodec.decode(currentUser().getInterests());
    }

    /** Lưu sở thích (lần đầu hoặc sửa sau); status = DONE. */
    public InterestsDTO saveMine(InterestsDTO request) {
        if (request == null) {
            throw new BadRequestServiceException("Thiếu dữ liệu sở thích", ENTITY_NAME, "invalidinterests");
        }
        List<Long> ids = new ArrayList<>(
            new LinkedHashSet<>(
                request.getCategoryIds() == null ? List.of() : request.getCategoryIds().stream().filter(Objects::nonNull).toList()
            )
        );
        int max = personalConfigService.getConfig().maxCategories();
        if (ids.isEmpty() || ids.size() > max) {
            throw new BadRequestServiceException("Vui lòng chọn từ 1 đến " + max + " danh mục", ENTITY_NAME, "invalidcategorycount");
        }
        if (categoryRepository.findAllById(ids).size() != ids.size()) {
            throw new BadRequestServiceException("Danh mục không tồn tại", ENTITY_NAME, "categorynotfound");
        }
        String keywords = StringUtils.trimToNull(StringUtils.normalizeSpace(request.getKeywords()));
        if (keywords != null && keywords.length() > MAX_KEYWORDS) {
            throw new BadRequestServiceException("Từ khóa tối đa " + MAX_KEYWORDS + " ký tự", ENTITY_NAME, "keywordstoolong");
        }
        String json = InterestsCodec.encodeDone(ids, keywords, Instant.now(clock));
        if (json.length() > MAX_JSON_LENGTH) {
            throw new BadRequestServiceException("Sở thích quá dài", ENTITY_NAME, "interesttoolong");
        }
        store(json);
        return InterestsCodec.decode(json);
    }

    /** Bỏ qua: status = SKIPPED, không hỏi lại. */
    public InterestsDTO skip() {
        String json = InterestsCodec.encodeSkipped(Instant.now(clock));
        store(json);
        return InterestsCodec.decode(json);
    }

    /**
     * Bỏ một danh mục (vừa bị admin xóa) khỏi sở thích của mọi người dùng, để lần sửa sở thích sau không bị lỗi
     * "Danh mục không tồn tại" và vector sở thích được sinh lại. Trả về số người dùng đã cập nhật.
     */
    public int removeCategoryFromAll(Long categoryId) {
        if (categoryId == null) {
            return 0;
        }
        int updated = 0;
        for (User user : userRepository.findAllWithInterestCategories()) {
            InterestsDTO current = InterestsCodec.decode(user.getInterests());
            if (!current.getCategoryIds().contains(categoryId)) {
                continue;
            }
            List<Long> remaining = current
                .getCategoryIds()
                .stream()
                .filter(id -> !categoryId.equals(id))
                .toList();
            user.setInterests(InterestsCodec.encodeDone(remaining, current.getKeywords(), Instant.now(clock)));
            userRepository.save(user);
            evictUserCaches(user);
            eventPublisher.publishEvent(new InterestsChangedEvent(user.getId()));
            updated++;
        }
        return updated;
    }

    private void store(String json) {
        User user = currentUser();
        user.setInterests(json);
        userRepository.save(user);
        evictUserCaches(user);
        eventPublisher.publishEvent(new InterestsChangedEvent(user.getId()));
    }

    private User currentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() ->
            new BadRequestServiceException("Chưa đăng nhập", ENTITY_NAME, "unauthorized")
        );
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản không tồn tại", ENTITY_NAME, "usernotfound"));
    }

    private void evictUserCaches(User user) {
        Cache byLogin = cacheManager.getCache(UserRepository.USERS_BY_LOGIN_CACHE);
        if (byLogin != null) {
            byLogin.evictIfPresent(user.getLogin());
        }
        Cache byEmail = cacheManager.getCache(UserRepository.USERS_BY_EMAIL_CACHE);
        if (byEmail != null && user.getEmail() != null) {
            byEmail.evictIfPresent(user.getEmail());
        }
    }
}
