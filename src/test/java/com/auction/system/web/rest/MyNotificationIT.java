package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.Notification;
import com.auction.system.domain.User;
import com.auction.system.repository.NotificationRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.service.NotificationService;
import java.time.Instant;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * Integration tests for {@link MyNotificationController}.
 */
@AutoConfigureMockMvc
@IntegrationTest
class MyNotificationIT {

    private static final String USER_A_LOGIN = "user_a_notif_it";
    private static final String USER_B_LOGIN = "user_b_notif_it";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationService notificationService;

    private User userA;
    private User userB;

    @BeforeEach
    void initData() {
        userA = createUser(USER_A_LOGIN, "user_a_notif_it@example.com", "User A");
        userB = createUser(USER_B_LOGIN, "user_b_notif_it@example.com", "User B");
    }

    private User createUser(String login, String email, String fullName) {
        User user = new User();
        user.setLogin(login);
        user.setEmail(email);
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setFullName(fullName);
        user.setFirstName(fullName);
        user.setLastName("Test");
        user.setLangKey("vi");
        return userRepository.saveAndFlush(user);
    }

    private Notification createNotification(User recipient, String type, String content, boolean isRead, Instant createdAt) {
        Notification notification = new Notification();
        notification.setRecipientId(recipient.getId());
        notification.setNotificationType(type);
        notification.setContent(content);
        notification.setIsRead(isRead);
        notification.setCreatedAt(createdAt);
        return notificationRepository.saveAndFlush(notification);
    }

    @Test
    @Transactional
    @WithMockUser(username = USER_A_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void listMyNotificationsFiltersSortsAndPaginates() throws Exception {
        Notification n1 = createNotification(userA, "OUTBID", "Bạn vừa bị vượt giá phiên #1", false, Instant.parse("2026-11-10T10:00:00Z"));
        Notification n2 = createNotification(
            userA,
            "PAYMENT",
            "Thanh toán đơn hàng #2 thành công",
            true,
            Instant.parse("2026-11-15T10:00:00Z")
        );
        Notification n3 = createNotification(userA, "SYSTEM", "Bảo trì hệ thống định kỳ", false, Instant.parse("2026-11-20T10:00:00Z"));
        // Other user's notification must NOT appear
        createNotification(userB, "OUTBID", "Thông báo của User B", false, Instant.parse("2026-11-25T10:00:00Z"));

        // 1. Default list -> sorted created_at desc (n3, n2, n1)
        mockMvc
            .perform(get("/api/me/notifications").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.totalElements").value(3))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(10))
            .andExpect(jsonPath("$.data.unreadCount").value(2))
            .andExpect(jsonPath("$.data.items", hasSize(3)))
            .andExpect(jsonPath("$.data.items[0].notificationId").value(n3.getId()))
            .andExpect(jsonPath("$.data.items[0].notificationType").value("SYSTEM"))
            .andExpect(jsonPath("$.data.items[0].content").value("Bảo trì hệ thống định kỳ"))
            .andExpect(jsonPath("$.data.items[0].isRead").value(false))
            .andExpect(jsonPath("$.data.items[0].targetType").value(nullValue()))
            .andExpect(jsonPath("$.data.items[0].targetId").value(nullValue()))
            .andExpect(jsonPath("$.data.items[1].notificationId").value(n2.getId()))
            .andExpect(jsonPath("$.data.items[1].isRead").value(true))
            .andExpect(jsonPath("$.data.items[2].notificationId").value(n1.getId()));

        // 2. Filter by isRead=false
        mockMvc
            .perform(get("/api/me/notifications").param("isRead", "false").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.unreadCount").value(2))
            .andExpect(jsonPath("$.data.items", hasSize(2)))
            .andExpect(jsonPath("$.data.items[0].notificationId").value(n3.getId()))
            .andExpect(jsonPath("$.data.items[1].notificationId").value(n1.getId()));

        // 3. Filter by isRead=true (unreadCount still returns total unread = 2)
        mockMvc
            .perform(get("/api/me/notifications").param("isRead", "true").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.unreadCount").value(2))
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].notificationId").value(n2.getId()));

        // 4. Filter by type (case-insensitive)
        mockMvc
            .perform(get("/api/me/notifications").param("type", "outbid").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items", hasSize(1)))
            .andExpect(jsonPath("$.data.items[0].notificationId").value(n1.getId()));

        // 5. Pagination
        mockMvc
            .perform(get("/api/me/notifications").param("page", "0").param("size", "2").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(3))
            .andExpect(jsonPath("$.data.page").value(0))
            .andExpect(jsonPath("$.data.size").value(2))
            .andExpect(jsonPath("$.data.items", hasSize(2)));
    }

    @Test
    @Transactional
    @WithMockUser(username = USER_A_LOGIN, authorities = AuthoritiesConstants.SELLER)
    void getMyNotificationDoesNotMarkAsRead() throws Exception {
        Notification unread = createNotification(
            userA,
            "MODERATION",
            "Sản phẩm đã được duyệt",
            false,
            Instant.parse("2026-11-18T08:00:00Z")
        );

        mockMvc
            .perform(get("/api/me/notifications/{id}", unread.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.notificationId").value(unread.getId()))
            .andExpect(jsonPath("$.data.notificationType").value("MODERATION"))
            .andExpect(jsonPath("$.data.content").value("Sản phẩm đã được duyệt"))
            .andExpect(jsonPath("$.data.isRead").value(false))
            .andExpect(jsonPath("$.data.targetType").value(nullValue()))
            .andExpect(jsonPath("$.data.targetId").value(nullValue()));

        Notification reloaded = notificationRepository.findById(unread.getId()).orElseThrow();
        assertThat(reloaded.getIsRead()).isFalse();

        mockMvc
            .perform(get("/api/me/notifications/unread-count").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.unreadCount").value(1));
    }

    @Test
    @Transactional
    @WithMockUser(username = USER_A_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void markAsReadMarksSingleNotificationAndUpdatesUnreadCount() throws Exception {
        Notification n1 = createNotification(userA, "AUCTION_WON", "Bạn đã thắng phiên #1", false, Instant.parse("2026-11-12T10:00:00Z"));
        createNotification(userA, "PAYMENT", "Vui lòng thanh toán", false, Instant.parse("2026-11-13T10:00:00Z"));

        mockMvc
            .perform(patch("/api/me/notifications/{id}/read", n1.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data").value(nullValue()));

        assertThat(notificationRepository.findById(n1.getId()).orElseThrow().getIsRead()).isTrue();

        mockMvc
            .perform(get("/api/me/notifications/unread-count").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.unreadCount").value(1));

        // Idempotent second call
        mockMvc
            .perform(patch("/api/me/notifications/{id}/read", n1.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").value(nullValue()));

        mockMvc
            .perform(get("/api/me/notifications/unread-count").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.unreadCount").value(1));
    }

    @Test
    @Transactional
    @WithMockUser(username = USER_A_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void markAllAsReadUpdatesOnlyCurrentUserNotifications() throws Exception {
        createNotification(userA, "OUTBID", "Unread 1", false, Instant.parse("2026-11-10T10:00:00Z"));
        createNotification(userA, "AUCTION_ENDING", "Unread 2", false, Instant.parse("2026-11-11T10:00:00Z"));
        createNotification(userA, "SYSTEM", "Already read", true, Instant.parse("2026-11-12T10:00:00Z"));
        Notification otherUnread = createNotification(userB, "SYSTEM", "User B unread", false, Instant.parse("2026-11-13T10:00:00Z"));

        mockMvc
            .perform(patch("/api/me/notifications/read-all").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.statusCode").value(200))
            .andExpect(jsonPath("$.data.updatedCount").value(2));

        mockMvc
            .perform(get("/api/me/notifications/unread-count").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.unreadCount").value(0));

        // Second call returns updatedCount = 0
        mockMvc
            .perform(patch("/api/me/notifications/read-all").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.updatedCount").value(0));

        // User B's notification remains unread
        assertThat(notificationRepository.findById(otherUnread.getId()).orElseThrow().getIsRead()).isFalse();
    }

    @Test
    @Transactional
    @WithMockUser(username = USER_A_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void accessingAnotherUsersOrMissingNotificationReturnsNotFound() throws Exception {
        Notification otherNotif = createNotification(
            userB,
            "SUPPORT_RESPONSE",
            "Phản hồi hỗ trợ cho User B",
            false,
            Instant.parse("2026-11-19T12:00:00Z")
        );

        mockMvc
            .perform(get("/api/me/notifications/{id}", otherNotif.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound());

        mockMvc
            .perform(patch("/api/me/notifications/{id}/read", otherNotif.getId()).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/me/notifications/{id}", 99999999L).accept(MediaType.APPLICATION_JSON)).andExpect(status().isNotFound());

        mockMvc
            .perform(patch("/api/me/notifications/{id}/read", 99999999L).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound());

        assertThat(notificationRepository.findById(otherNotif.getId()).orElseThrow().getIsRead()).isFalse();
    }

    @Test
    @Transactional
    void unauthenticatedRequestsReturnUnauthorized() throws Exception {
        mockMvc.perform(get("/api/me/notifications").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/me/notifications/unread-count").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());

        mockMvc.perform(patch("/api/me/notifications/read-all").accept(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
    }

    @Test
    @Transactional
    @WithMockUser(username = USER_A_LOGIN, authorities = AuthoritiesConstants.BIDDER)
    void notifyHelperCreatesUnreadNotificationForRecipient() throws Exception {
        Notification created = notificationService.notify(userA.getId(), "system", "Thông báo từ hệ thống");
        assertThat(created.getId()).isNotNull();
        assertThat(created.getNotificationType()).isEqualTo("SYSTEM");
        assertThat(created.getIsRead()).isFalse();

        mockMvc
            .perform(get("/api/me/notifications/unread-count").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.unreadCount").value(1));
    }
}
