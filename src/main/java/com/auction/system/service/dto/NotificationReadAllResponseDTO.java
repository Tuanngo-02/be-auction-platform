package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class NotificationReadAllResponseDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private int updatedCount;

    public NotificationReadAllResponseDTO() {}

    public NotificationReadAllResponseDTO(int updatedCount) {
        this.updatedCount = updatedCount;
    }

    public int getUpdatedCount() {
        return updatedCount;
    }

    public void setUpdatedCount(int updatedCount) {
        this.updatedCount = updatedCount;
    }
}
