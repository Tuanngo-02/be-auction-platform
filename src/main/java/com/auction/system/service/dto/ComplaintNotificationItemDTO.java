package com.auction.system.service.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;

public class ComplaintNotificationItemDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long notificationId;
    private String notificationType;
    private String content;

    @JsonProperty("isRead")
    private boolean read;

    private Instant createdAt;

    public ComplaintNotificationItemDTO() {}

    public ComplaintNotificationItemDTO(Long notificationId, String notificationType, String content, boolean read, Instant createdAt) {
        this.notificationId = notificationId;
        this.notificationType = notificationType;
        this.content = content;
        this.read = read;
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
    public boolean isRead() {
        return read;
    }

    @JsonProperty("isRead")
    public void setRead(boolean read) {
        this.read = read;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
