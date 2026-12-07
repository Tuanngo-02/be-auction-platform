package com.auction.system.web.rest;

import com.auction.system.service.BadRequestServiceException;
import com.auction.system.service.FileStorageService;
import com.auction.system.service.SellerVerificationService;
import com.auction.system.service.UserInterestService;
import com.auction.system.service.UserProfileService;
import com.auction.system.service.dto.*;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/users/me")
@PreAuthorize("isAuthenticated()")
public class UserProfileController {

    private final UserProfileService userProfileService;
    private final FileStorageService fileStorageService;
    private final UserInterestService userInterestService;
    private final SellerVerificationService sellerVerificationService;

    public UserProfileController(
        UserProfileService userProfileService,
        FileStorageService fileStorageService,
        UserInterestService userInterestService,
        SellerVerificationService sellerVerificationService
    ) {
        this.userProfileService = userProfileService;
        this.fileStorageService = fileStorageService;
        this.userInterestService = userInterestService;
        this.sellerVerificationService = sellerVerificationService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<UserProfileDTO>> getMyProfile() {
        return ResponseEntity.ok(ApiResponse.success(userProfileService.getMyProfile()));
    }

    @PutMapping
    public ResponseEntity<ApiResponse<UserProfileDTO>> updateMyProfile(@Valid @RequestBody UpdateProfileDTO req) {
        return ResponseEntity.ok(ApiResponse.success(userProfileService.updateMyProfile(req)));
    }

    @PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<UserProfileDTO>> uploadAvatar(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestServiceException("Ảnh đại diện không được để trống", "file", "fileempty");
        }
        try (InputStream inputStream = file.getInputStream()) {
            FileUploadResponseDTO uploaded = fileStorageService.store(
                file.getOriginalFilename(),
                file.getContentType(),
                file.getSize(),
                inputStream,
                "AVATAR"
            );
            return ResponseEntity.ok(ApiResponse.success(userProfileService.updateMyAvatar(uploaded.getFileUrl())));
        } catch (IOException ex) {
            throw new BadRequestServiceException("Không thể đọc tệp ảnh đại diện", "file", "filereaderror");
        }
    }

    @PatchMapping("/password")
    public ResponseEntity<ApiResponse<Void>> changePassword(@Valid @RequestBody PasswordChangeDTO req) {
        userProfileService.changePassword(req);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @GetMapping("/sessions")
    public ResponseEntity<ApiResponse<List<LoginSessionDTO>>> getActiveSessions() {
        return ResponseEntity.ok(ApiResponse.success(userProfileService.getActiveSessions()));
    }

    @DeleteMapping("/sessions/{sessionId}")
    public ResponseEntity<ApiResponse<Void>> revokeSession(@PathVariable("sessionId") Long sessionId) {
        userProfileService.revokeSession(sessionId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @GetMapping("/addresses")
    public ResponseEntity<ApiResponse<List<AddressDTO>>> getUserAddresses() {
        return ResponseEntity.ok(ApiResponse.success(userProfileService.getUserAddresses()));
    }

    @PostMapping("/addresses")
    public ResponseEntity<ApiResponse<AddressDTO>> createUserAddress(@Valid @RequestBody AddressDTO req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(userProfileService.createUserAddress(req)));
    }

    @DeleteMapping("/addresses/{addressId}")
    public ResponseEntity<ApiResponse<Void>> deleteUserAddress(@PathVariable("addressId") Long addressId) {
        userProfileService.deleteUserAddress(addressId);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @PostMapping(value = "/seller-verification", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('ROLE_BIDDER')")
    public ResponseEntity<ApiResponse<Map<String, String>>> submitSellerVerification(@Valid @RequestBody SellerVerificationDTO req) {
        return ResponseEntity.ok(ApiResponse.success(sellerVerificationService.submit(req)));
    }

    @PostMapping(value = "/seller-verification", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('ROLE_BIDDER')")
    public ResponseEntity<ApiResponse<Map<String, String>>> uploadSellerVerification(
        @RequestParam String idCardNumber,
        @RequestParam MultipartFile front,
        @RequestParam MultipartFile back
    ) {
        return ResponseEntity.ok(ApiResponse.success(sellerVerificationService.submit(idCardNumber, front, back)));
    }

    @GetMapping("/activities")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getMyActivities(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        return ResponseEntity.ok(ApiResponse.success(userProfileService.getMyActivities(page, size)));
    }

    /** Sở thích đã chọn ({@code status} null = chưa từng được hỏi). */
    @GetMapping("/interests")
    public ResponseEntity<ApiResponse<InterestsDTO>> getMyInterests() {
        return ResponseEntity.ok(ApiResponse.success(userInterestService.getMine()));
    }

    /** Lưu sở thích (lần đầu hoặc sửa trong trang hồ sơ): {"categoryIds":[1,4],"keywords":"đồng hồ cơ cổ"}. */
    @PutMapping("/interests")
    public ResponseEntity<ApiResponse<InterestsDTO>> saveMyInterests(@RequestBody InterestsDTO req) {
        return ResponseEntity.ok(ApiResponse.success(userInterestService.saveMine(req)));
    }

    /** Bỏ qua hộp thoại chọn sở thích; không hỏi lại. */
    @PostMapping("/interests/skip")
    public ResponseEntity<ApiResponse<InterestsDTO>> skipMyInterests() {
        return ResponseEntity.ok(ApiResponse.success(userInterestService.skip()));
    }
}
