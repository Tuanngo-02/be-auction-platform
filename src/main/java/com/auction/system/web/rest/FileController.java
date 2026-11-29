package com.auction.system.web.rest;

import com.auction.system.service.BadRequestServiceException;
import com.auction.system.service.FileStorageService;
import com.auction.system.service.ResourceNotFoundException;
import com.auction.system.service.dto.ApiResponse;
import com.auction.system.service.dto.FileUploadResponseDTO;
import java.io.IOException;
import java.io.InputStream;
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

    public FileController(FileStorageService fileStorageService) {
        this.fileStorageService = fileStorageService;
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
        try (InputStream inputStream = file.getInputStream()) {
            FileUploadResponseDTO response = fileStorageService.store(
                file.getOriginalFilename(),
                file.getContentType(),
                file.getSize(),
                inputStream,
                purpose
            );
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
