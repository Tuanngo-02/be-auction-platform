package com.auction.system.web.rest;

import com.auction.system.service.CategoryAdminService;
import com.auction.system.service.CategoryAdminService.AdminCategory;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Quản lý danh mục sản phẩm. {@code /api/admin/auction/**} đã giới hạn role trong SecurityConfiguration;
 * {@code @PreAuthorize} nhắc lại để rõ ràng. Danh sách công khai vẫn ở {@code GET /api/categories}.
 */
@RestController
@RequestMapping("/api/admin/auction/categories")
@PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN', 'ROLE_SYSTEM_ADMIN', 'ROLE_AUCTION_ADMIN')")
public class AdminCategoryController {

    private final CategoryAdminService service;

    public AdminCategoryController(CategoryAdminService service) {
        this.service = service;
    }

    public record CategoryRequest(String categoryName) {}

    @GetMapping
    public ResponseEntity<ApiResponse<List<AdminCategory>>> list() {
        return ResponseEntity.ok(ApiResponse.success(service.list()));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<AdminCategory>> create(@RequestBody CategoryRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(service.create(req == null ? null : req.categoryName())));
    }

    @PutMapping("/{id:\\d+}")
    public ResponseEntity<ApiResponse<AdminCategory>> update(@PathVariable Long id, @RequestBody CategoryRequest req) {
        return ResponseEntity.ok(ApiResponse.success(service.update(id, req == null ? null : req.categoryName())));
    }

    @DeleteMapping("/{id:\\d+}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
