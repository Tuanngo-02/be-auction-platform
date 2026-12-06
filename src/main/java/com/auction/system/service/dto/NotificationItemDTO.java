package com.auction.system.service.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class NotificationItemDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long notificationId;
    private String notificationType;
    private String content;

    @JsonProperty("isRead")
    private Boolean isRead;

    private String targetType;
    private Long targetId;
    private Instant createdAt;

    public NotificationItemDTO() {}

    public NotificationItemDTO(
        Long notificationId,
        String notificationType,
        String content,
        Boolean isRead,
        String targetType,
        Long targetId,
        Instant createdAt
    ) {
        this.notificationId = notificationId;
        this.notificationType = notificationType;
        this.content = content;
        this.isRead = isRead;
        this.targetType = targetType;
        this.targetId = targetId;
        this.createdAt = createdAt;
    }

    public Long getNotificationId() {
        return notificationId;
    }

    public void setNotificationId(Long notificationId) {
        this.notificationId = notificationId;
    }

    public String getNotificationType() {
        return notificationType;
    }

    public void setNotificationType(String notificationType) {
        this.notificationType = notificationType;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    @JsonProperty("isRead")
    public Boolean getIsRead() {
        return isRead;
    }

    @JsonProperty("isRead")
    public void setIsRead(Boolean isRead) {
        this.isRead = isRead;
    }

    public String getTargetType() {
        return targetType;
    }

    public void setTargetType(String targetType) {
        this.targetType = targetType;
    }

    public Long getTargetId() {
        return targetId;
    }

    public void setTargetId(Long targetId) {
        this.targetId = targetId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
