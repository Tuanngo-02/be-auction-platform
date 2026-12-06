package com.auction.system.web.rest;

import com.auction.system.security.SecurityUtils;
import com.auction.system.service.PersonalRecommendationService;
import com.auction.system.service.PersonalRecommendationService.ForYouResult;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Gợi ý cá nhân hóa cho người dùng đã đăng nhập. Khách dùng GET /api/auctions/hot. */
@RestController
@RequestMapping("/api/recommendations")
@PreAuthorize("isAuthenticated()")
public class RecommendationController {

    private final PersonalRecommendationService personalRecommendationService;

    public RecommendationController(PersonalRecommendationService personalRecommendationService) {
        this.personalRecommendationService = personalRecommendationService;
    }

    /** GET /api/recommendations/for-you?limit=10 → {source: HISTORY | INTERESTS | POPULAR, items: [thẻ phiên + score]}. */
    @GetMapping("/for-you")
    public ResponseEntity<ApiResponse<ForYouResult>> getForYou(@RequestParam(value = "limit", required = false) Integer limit) {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new ResourceNotFoundException("Chưa đăng nhập"));
        return ResponseEntity.ok(ApiResponse.success(personalRecommendationService.getForYou(login, limit)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
