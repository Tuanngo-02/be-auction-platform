package com.auction.system.web.rest;

import com.auction.system.service.AiImageCheckService;
import com.auction.system.service.BadRequestServiceException;
import com.auction.system.service.FileStorageService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.FileUploadResponseDTO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/files")
public class FileController {

    private final FileStorageService fileStorageService;
    private final AiImageCheckService aiImageCheckService;

    public FileController(FileStorageService fileStorageService) {
        this(fileStorageService, null);
    }

    @Autowired
    public FileController(FileStorageService fileStorageService, AiImageCheckService aiImageCheckService) {
        this.fileStorageService = fileStorageService;
        this.aiImageCheckService = aiImageCheckService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<FileUploadResponseDTO>> uploadFile(
        @RequestParam("file") MultipartFile file,
        @RequestParam(value = "purpose", required = false, defaultValue = "PRODUCT_IMAGE") String purpose
    ) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestServiceException("Tệp tải lên không được để trống", "file", "fileempty");
        }
        try {
            byte[] bytes = file.getBytes();
            // Kiểm tra định dạng trước để tệp không hợp lệ không tốn một lượt gọi AI
            FileStorageService.ValidatedFile validated = fileStorageService.validate(
                file.getOriginalFilename(),
                file.getContentType(),
                file.getSize(),
                new ByteArrayInputStream(bytes),
                purpose
            );
            AiImageCheckService.AiCheckResult aiCheckResult = null;
            if ("PRODUCT_IMAGE".equals(validated.purpose()) && aiImageCheckService != null) {
                aiCheckResult = aiImageCheckService.verifyProductImageBytesBeforeUpload(
                    file.getOriginalFilename(),
                    validated.contentType(),
                    validated.content()
                );
            }
            FileUploadResponseDTO response = fileStorageService.store(validated);
            if (aiCheckResult != null && aiCheckResult.checked()) {
                response.setAiGenerated(aiCheckResult.aiGenerated());
                response.setAiProbability(aiCheckResult.fakeProbability());
                response.setAiLabel(aiCheckResult.label());
                response.setNeedsReview(aiCheckResult.needsReview());
            }
            return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(response));
        } catch (IOException ex) {
            throw new BadRequestServiceException("Không thể đọc nội dung tệp tải lên", "file", "filereaderror");
        }
    }

    @GetMapping("/{fileName}")
    public ResponseEntity<byte[]> getFile(@PathVariable("fileName") String fileName) {
        FileStorageService.StoredFile storedFile = fileStorageService.load(fileName);
        MediaType mediaType = MediaType.parseMediaType(storedFile.contentType());
        return ResponseEntity.ok().contentType(mediaType).contentLength(storedFile.content().length).body(storedFile.content());
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, ex.getMessage()));
    }
}
