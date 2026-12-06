package com.auction.system.web.rest;

import com.auction.system.repository.CategoryRepository;
import com.auction.system.service.CategoryAffinityService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Người quan tâm Đồng hồ cũng xem: Máy ảnh, Trang sức" (công khai).
 * Tách controller riêng để không sửa {@code CategoryController} có sẵn.
 */
@RestController
@RequestMapping("/api/categories")
public class CategoryRelatedController {

    private final CategoryAffinityService categoryAffinityService;
    private final CategoryRepository categoryRepository;

    public CategoryRelatedController(CategoryAffinityService categoryAffinityService, CategoryRepository categoryRepository) {
        this.categoryAffinityService = categoryAffinityService;
        this.categoryRepository = categoryRepository;
    }

    /** GET /api/categories/{id}/related → {categoryId, categoryName, related: [{categoryId, categoryName, score, coUsers}]}. */
    @GetMapping("/{categoryId:\\d+}/related")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getRelated(@PathVariable Long categoryId) {
        var category = categoryRepository.findById(categoryId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy danh mục"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("categoryId", category.getId());
        data.put("categoryName", category.getCategoryName());
        data.put("related", categoryAffinityService.relatedOf(categoryId));
        return ResponseEntity.ok(ApiResponse.success(data));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
