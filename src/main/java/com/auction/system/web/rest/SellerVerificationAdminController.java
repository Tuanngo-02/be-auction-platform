package com.auction.system.web.rest;

import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.SellerVerificationService;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.PageResponseDTO;
import com.auction.system.service.dto.SellerVerificationReviewDTO.*;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/accounts/seller-verifications")
@PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
public class SellerVerificationAdminController {

    private final SellerVerificationService service;

    public SellerVerificationAdminController(SellerVerificationService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponseDTO<Summary>>> list(
        @RequestParam(defaultValue = "PENDING") String status,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.list(status, page, size)));
    }

    @GetMapping("/{id:\\d+}")
    public ResponseEntity<ApiResponse<Detail>> detail(@PathVariable Long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.detail(id)));
    }

    @GetMapping("/{id:\\d+}/images/{side:front|back}")
    public ResponseEntity<byte[]> image(@PathVariable Long id, @PathVariable String side, @RequestParam long revision) {
        var image = service.image(id, revision, side);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(image.mediaType())).body(image.bytes());
    }

    @PatchMapping("/{id:\\d+}")
    public ResponseEntity<ApiResponse<Summary>> decide(@PathVariable Long id, @Valid @RequestBody Decision decision) {
        return ResponseEntity.ok(ApiResponse.success(service.decide(id, decision)));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(404).body(ApiResponse.error(404, ex.getMessage()));
    }
}
