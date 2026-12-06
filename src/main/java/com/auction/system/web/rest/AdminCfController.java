package com.auction.system.web.rest;

import com.auction.system.service.CategoryAffinityConfigService;
import com.auction.system.service.CategoryAffinityService;
import com.auction.system.service.CategoryAffinityService.Snapshot;
import com.auction.system.service.CfAdminService;
import com.auction.system.service.CfAdminService.UpdateConfigRequest;
import com.auction.system.service.ExploreMetricsService;
import com.auction.system.service.dto.ApiResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Quản trị CF: tham số "Người xem phiên này cũng quan tâm", bảng liên kết danh mục (khám phá trong "Dành cho bạn")
 * và số liệu hiệu quả của phần khám phá.
 */
@RestController
@RequestMapping("/api/admin/cf")
@PreAuthorize("hasAnyAuthority('ROLE_SUPER_ADMIN', 'ROLE_SYSTEM_ADMIN')")
public class AdminCfController {

    private final CfAdminService cfAdminService;
    private final CategoryAffinityService categoryAffinityService;
    private final CategoryAffinityConfigService affinityConfigService;
    private final ExploreMetricsService exploreMetricsService;

    public AdminCfController(
        CfAdminService cfAdminService,
        CategoryAffinityService categoryAffinityService,
        CategoryAffinityConfigService affinityConfigService,
        ExploreMetricsService exploreMetricsService
    ) {
        this.cfAdminService = cfAdminService;
        this.categoryAffinityService = categoryAffinityService;
        this.affinityConfigService = affinityConfigService;
        this.exploreMetricsService = exploreMetricsService;
    }

    @GetMapping("/config")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getConfig() {
        return ResponseEntity.ok(ApiResponse.success(cfAdminService.getConfig()));
    }

    @PutMapping("/config")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateConfig(@RequestBody UpdateConfigRequest request) {
        return ResponseEntity.ok(ApiResponse.success(cfAdminService.updateConfig(request)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<Map<String, Object>>> refresh() {
        return ResponseEntity.ok(ApiResponse.success(cfAdminService.refresh()));
    }

    /** Toàn bộ bảng liên kết danh mục: mọi cặp có đủ người chung (co_users, sim) và danh sách liên quan đã lọc. */
    @GetMapping("/category-affinity")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getCategoryAffinity() {
        Snapshot s = categoryAffinityService.current();
        List<Map<String, Object>> pairs = new ArrayList<>();
        s.pairs().forEach(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("categoryA", p.categoryA());
            row.put("categoryAName", s.names().get(p.categoryA()));
            row.put("categoryB", p.categoryB());
            row.put("categoryBName", s.names().get(p.categoryB()));
            row.put("coUsers", p.coUsers());
            row.put("usersA", p.usersA());
            row.put("usersB", p.usersB());
            row.put("sim", Math.round(p.sim() * 10000d) / 10000d);
            boolean kept = s
                .related()
                .getOrDefault(p.categoryA(), List.of())
                .stream()
                .anyMatch(r -> r.categoryId().equals(p.categoryB()));
            row.put("kept", kept);
            pairs.add(row);
        });
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("refreshedAt", s.refreshedAtMillis() > 0 ? Instant.ofEpochMilli(s.refreshedAtMillis()) : null);
        data.put("config", affinityConfigService.getConfig());
        data.put("pairs", pairs);
        data.put("related", s.related());
        return ResponseEntity.ok(ApiResponse.success(data));
    }

    @PostMapping("/category-affinity/refresh")
    public ResponseEntity<ApiResponse<Map<String, Object>>> refreshCategoryAffinity() {
        return ResponseEntity.ok(ApiResponse.success(categoryAffinityService.refresh()));
    }

    /** Tỉ lệ bấm của thẻ thường (PERSONAL) và thẻ khám phá (EXPLORE) trong "Dành cho bạn". */
    @GetMapping("/explore-metrics")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getExploreMetrics() {
        return ResponseEntity.ok(ApiResponse.success(exploreMetricsService.getMetrics()));
    }
}
