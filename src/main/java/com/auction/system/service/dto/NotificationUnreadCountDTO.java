package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class NotificationUnreadCountDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private long unreadCount;

    public NotificationUnreadCountDTO() {}

    public NotificationUnreadCountDTO(long unreadCount) {
        this.unreadCount = unreadCount;
    }

    public long getUnreadCount() {
        return unreadCount;
    }

    public void setUnreadCount(long unreadCount) {
        this.unreadCount = unreadCount;
    }
}
