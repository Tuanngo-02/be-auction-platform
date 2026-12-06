package com.auction.system.web.rest;

import com.auction.system.service.CategoryService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.CategoryDTO;
import com.auction.system.service.dto.ProductConditionDTO;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<CategoryDTO>>> getCategories() {
        return ResponseEntity.ok(ApiResponse.success(categoryService.findAll()));
    }

    @GetMapping("/conditions")
    public ResponseEntity<ApiResponse<List<ProductConditionDTO>>> getConditions() {
        return ResponseEntity.ok(ApiResponse.success(categoryService.findAllConditions()));
    }
}
