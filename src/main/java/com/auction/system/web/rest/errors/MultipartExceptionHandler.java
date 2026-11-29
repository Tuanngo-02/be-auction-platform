package com.auction.system.web.rest.errors;

import com.auction.system.service.dto.ApiResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/**
 * Translates multipart upload errors into Vietnamese 400 responses matching the API contract.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MultipartExceptionHandler {

    public static final String FILE_TOO_LARGE_MESSAGE = "Kích thước tệp vượt quá giới hạn tối đa 10MB";
    private static final String INVALID_MULTIPART_MESSAGE = "Yêu cầu tải tệp không hợp lệ";

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(
            ApiResponse.error(HttpStatus.BAD_REQUEST.value(), FILE_TOO_LARGE_MESSAGE)
        );
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMultipartException(MultipartException ex) {
        String message = isSizeLimitCause(ex) ? FILE_TOO_LARGE_MESSAGE : INVALID_MULTIPART_MESSAGE;
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(HttpStatus.BAD_REQUEST.value(), message));
    }

    private boolean isSizeLimitCause(Throwable ex) {
        Throwable current = ex;
        while (current != null) {
            String className = current.getClass().getSimpleName();
            if (
                current instanceof MaxUploadSizeExceededException ||
                className.contains("SizeLimitExceeded") ||
                className.contains("SizeException")
            ) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
