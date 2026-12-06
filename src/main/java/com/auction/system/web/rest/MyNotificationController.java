package com.auction.system.web.rest;

import com.auction.system.service.NotificationService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.NotificationItemDTO;
import com.auction.system.service.dto.NotificationPageDTO;
import com.auction.system.service.dto.NotificationReadAllResponseDTO;
import com.auction.system.service.dto.NotificationUnreadCountDTO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/notifications")
@PreAuthorize("isAuthenticated()")
public class MyNotificationController {

    private final NotificationService notificationService;

    public MyNotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<NotificationPageDTO>> listMyNotifications(
        @RequestParam(value = "isRead", required = false) Boolean isRead,
        @RequestParam(value = "type", required = false) String type,
        @RequestParam(value = "page", defaultValue = "0") int page,
        @RequestParam(value = "size", defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(notificationService.listMyNotifications(isRead, type, page, size)));
    }

    @GetMapping("/{id:\\d+}")
    public ResponseEntity<ApiResponse<NotificationItemDTO>> getMyNotification(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.success(notificationService.getMyNotification(id)));
    }

    @PatchMapping("/{id:\\d+}/read")
    public ResponseEntity<ApiResponse<Void>> markAsRead(@PathVariable("id") Long id) {
        notificationService.markAsRead(id);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @PatchMapping("/read-all")
    public ResponseEntity<ApiResponse<NotificationReadAllResponseDTO>> markAllAsRead() {
        return ResponseEntity.ok(ApiResponse.success(notificationService.markAllAsRead()));
    }

    @GetMapping("/unread-count")
    public ResponseEntity<ApiResponse<NotificationUnreadCountDTO>> getUnreadCount() {
        return ResponseEntity.ok(ApiResponse.success(notificationService.getUnreadCount()));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
