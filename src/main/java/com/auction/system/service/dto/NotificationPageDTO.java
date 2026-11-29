package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

public class NotificationPageDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private List<NotificationItemDTO> items;
    private long totalElements;
    private int page;
    private int size;
    private long unreadCount;

    public NotificationPageDTO() {}

    public NotificationPageDTO(List<NotificationItemDTO> items, long totalElements, int page, int size, long unreadCount) {
        this.items = items;
        this.totalElements = totalElements;
        this.page = page;
        this.size = size;
        this.unreadCount = unreadCount;
    }

    public List<NotificationItemDTO> getItems() {
        return items;
    }

    public void setItems(List<NotificationItemDTO> items) {
        this.items = items;
    }

    public long getTotalElements() {
        return totalElements;
    }

    public void setTotalElements(long totalElements) {
        this.totalElements = totalElements;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int getSize() {
        return size;
    }

    public void setSize(int size) {
        this.size = size;
    }

    public long getUnreadCount() {
        return unreadCount;
    }

    public void setUnreadCount(long unreadCount) {
        this.unreadCount = unreadCount;
    }
}
