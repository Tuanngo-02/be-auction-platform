package com.auction.system.service;

import com.auction.system.domain.Notification;
import com.auction.system.domain.User;
import com.auction.system.repository.NotificationRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.NotificationItemDTO;
import com.auction.system.service.dto.NotificationPageDTO;
import com.auction.system.service.dto.NotificationReadAllResponseDTO;
import com.auction.system.service.dto.NotificationUnreadCountDTO;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class NotificationService {

    private static final String ENTITY_NAME = "notification";

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;

    public NotificationService(NotificationRepository notificationRepository, UserRepository userRepository) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
    }

    /**
     * Public helper for other modules to create a notification for a recipient.
     */
    @Transactional
    public Notification notify(Long recipientId, String type, String content) {
        if (recipientId == null) {
            throw new BadRequestServiceException("Người nhận thông báo không được để trống", ENTITY_NAME, "recipientrequired");
        }
        if (StringUtils.isBlank(type)) {
            throw new BadRequestServiceException("Loại thông báo không được để trống", ENTITY_NAME, "typerequired");
        }
        if (StringUtils.isBlank(content)) {
            throw new BadRequestServiceException("Nội dung thông báo không được để trống", ENTITY_NAME, "contentrequired");
        }

        Notification notification = new Notification();
        notification.setRecipientId(recipientId);
        notification.setNotificationType(type.trim().toUpperCase(Locale.ROOT));
        notification.setContent(content.trim());
        notification.setIsRead(Boolean.FALSE);
        notification.setCreatedAt(Instant.now());
        return notificationRepository.save(notification);
    }

    public NotificationPageDTO listMyNotifications(Boolean isRead, String type, int page, int size) {
        User currentUser = getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"));
        Pageable pageable = PageRequest.of(safePage, safeSize, sort);

        Specification<Notification> spec = buildSpec(currentUser.getId(), isRead, type);
        Page<Notification> notificationPage = notificationRepository.findAll(spec, pageable);
        long unreadCount = notificationRepository.countByRecipientIdAndIsReadFalse(currentUser.getId());

        List<NotificationItemDTO> items = notificationPage.getContent().stream().map(this::toItemDTO).toList();
        return new NotificationPageDTO(items, notificationPage.getTotalElements(), safePage, safeSize, unreadCount);
    }

    public NotificationItemDTO getMyNotification(Long notificationId) {
        User currentUser = getCurrentUser();
        Notification notification = notificationRepository
            .findByIdAndRecipientId(notificationId, currentUser.getId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy thông báo"));
        return toItemDTO(notification);
    }

    @Transactional
    public void markAsRead(Long notificationId) {
        User currentUser = getCurrentUser();
        Notification notification = notificationRepository
            .findByIdAndRecipientId(notificationId, currentUser.getId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy thông báo"));
        if (!Boolean.TRUE.equals(notification.getIsRead())) {
            notification.setIsRead(Boolean.TRUE);
            notificationRepository.save(notification);
        }
    }

    @Transactional
    public NotificationReadAllResponseDTO markAllAsRead() {
        User currentUser = getCurrentUser();
        int updatedCount = notificationRepository.markAllAsReadByRecipientId(currentUser.getId());
        return new NotificationReadAllResponseDTO(updatedCount);
    }

    public NotificationUnreadCountDTO getUnreadCount() {
        User currentUser = getCurrentUser();
        long unreadCount = notificationRepository.countByRecipientIdAndIsReadFalse(currentUser.getId());
        return new NotificationUnreadCountDTO(unreadCount);
    }

    private Specification<Notification> buildSpec(Long recipientId, Boolean isRead, String type) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("recipientId"), recipientId));
            if (isRead != null) {
                predicates.add(cb.equal(root.get("isRead"), isRead));
            }
            if (StringUtils.isNotBlank(type)) {
                String normalizedType = type.trim().toUpperCase(Locale.ROOT);
                predicates.add(cb.equal(cb.upper(root.<String>get("notificationType")), normalizedType));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private NotificationItemDTO toItemDTO(Notification notification) {
        return new NotificationItemDTO(
            notification.getId(),
            notification.getNotificationType(),
            notification.getContent(),
            Boolean.TRUE.equals(notification.getIsRead()),
            null,
            null,
            notification.getCreatedAt()
        );
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản người dùng không tồn tại", ENTITY_NAME, "usernotfound"));
    }
}
