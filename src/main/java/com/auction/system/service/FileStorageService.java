package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.service.dto.FileUploadResponseDTO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class FileStorageService {

    private static final String ENTITY_NAME = "file";
    private static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif", "pdf");
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
        "image/jpeg",
        "image/png",
        "image/webp",
        "image/gif",
        "application/pdf"
    );
    private static final Set<String> ALLOWED_PURPOSES = Set.of("PRODUCT_IMAGE", "EVIDENCE", "AVATAR");
    private static final Map<String, String> EXTENSION_CONTENT_TYPES = Map.of(
        "jpg",
        "image/jpeg",
        "jpeg",
        "image/jpeg",
        "png",
        "image/png",
        "webp",
        "image/webp",
        "gif",
        "image/gif",
        "pdf",
        "application/pdf"
    );
    /** Đuôi tệp dùng khi lưu nếu đuôi gốc không khớp với định dạng thật của ảnh. */
    private static final Map<String, String> CONTENT_TYPE_EXTENSIONS = Map.of(
        "image/jpeg",
        "jpg",
        "image/png",
        "png",
        "image/webp",
        "webp",
        "image/gif",
        "gif"
    );
    private static final Pattern SAFE_FILENAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private final ApplicationProperties applicationProperties;
    private final CloudinaryStorageService cloudinaryStorageService;

    public FileStorageService(ApplicationProperties applicationProperties) {
        this(applicationProperties, null);
    }

    @Autowired
    public FileStorageService(ApplicationProperties applicationProperties, CloudinaryStorageService cloudinaryStorageService) {
        this.applicationProperties = applicationProperties;
        this.cloudinaryStorageService = cloudinaryStorageService;
    }

    public FileUploadResponseDTO store(String originalFilename, String contentType, long size, InputStream inputStream, String purpose) {
        return store(validate(originalFilename, contentType, size, inputStream, purpose));
    }

    /**
     * Kiểm tra tệp theo nội dung thật, chưa lưu. Ảnh sai đuôi (ví dụ WebP mang đuôi .jpg) vẫn được chấp nhận và
     * nhận lại đuôi đúng; ảnh giả dạng PDF hoặc ngược lại thì bị từ chối.
     */
    public ValidatedFile validate(String originalFilename, String contentType, long size, InputStream inputStream, String purpose) {
        if (inputStream == null || size <= 0) {
            throw new BadRequestServiceException("Tệp tải lên không được để trống", ENTITY_NAME, "fileempty");
        }
        if (size > MAX_FILE_SIZE_BYTES) {
            throw new BadRequestServiceException("Kích thước tệp vượt quá giới hạn tối đa 10MB", ENTITY_NAME, "filetoolarge");
        }

        String normalizedPurpose = StringUtils.isBlank(purpose) ? "PRODUCT_IMAGE" : purpose.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PURPOSES.contains(normalizedPurpose)) {
            throw new BadRequestServiceException(
                "Mục đích tải tệp không hợp lệ. Chỉ chấp nhận PRODUCT_IMAGE, AVATAR hoặc EVIDENCE",
                ENTITY_NAME,
                "invalidpurpose"
            );
        }

        String extension = extractExtension(originalFilename);
        if (extension == null || !ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BadRequestServiceException(
                "Định dạng tệp không được hỗ trợ. Chỉ chấp nhận ảnh (jpg, jpeg, png, webp, gif) và pdf",
                ENTITY_NAME,
                "invalidfiletype"
            );
        }

        String expectedContentType = EXTENSION_CONTENT_TYPES.get(extension);
        String normalizedClientContentType = normalizeContentType(contentType);
        if (
            normalizedClientContentType != null &&
            !"application/octet-stream".equals(normalizedClientContentType) &&
            !ALLOWED_CONTENT_TYPES.contains(normalizedClientContentType)
        ) {
            throw new BadRequestServiceException(
                "Loại nội dung tệp không hợp lệ. Chỉ chấp nhận ảnh và pdf",
                ENTITY_NAME,
                "invalidcontenttype"
            );
        }

        byte[] content = readAllUpToLimit(inputStream, MAX_FILE_SIZE_BYTES + 1);
        if (content.length == 0) {
            throw new BadRequestServiceException("Tệp tải lên không được để trống", ENTITY_NAME, "fileempty");
        }
        if (content.length > MAX_FILE_SIZE_BYTES) {
            throw new BadRequestServiceException("Kích thước tệp vượt quá giới hạn tối đa 10MB", ENTITY_NAME, "filetoolarge");
        }

        String detectedContentType = detectContentType(content, content.length);
        if (detectedContentType == null) {
            throw new BadRequestServiceException(
                "Nội dung tệp không hợp lệ hoặc không được hỗ trợ. Chỉ chấp nhận ảnh (jpg, jpeg, png, webp, gif) và pdf",
                ENTITY_NAME,
                "invalidfilecontent"
            );
        }
        if (!isSameKind(detectedContentType, expectedContentType)) {
            throw new BadRequestServiceException(
                "Phần mở rộng tệp không khớp với nội dung thực tế của tệp",
                ENTITY_NAME,
                "filetypecontentmismatch"
            );
        }
        if (
            normalizedClientContentType != null &&
            !"application/octet-stream".equals(normalizedClientContentType) &&
            !isSameKind(detectedContentType, normalizedClientContentType)
        ) {
            throw new BadRequestServiceException(
                "Loại nội dung tệp không khớp với nội dung thực tế của tệp",
                ENTITY_NAME,
                "contenttypemismatch"
            );
        }
        if ("PRODUCT_IMAGE".equals(normalizedPurpose) && !isImage(detectedContentType)) {
            throw new BadRequestServiceException(
                "Ảnh sản phẩm phải là tệp ảnh (jpg, jpeg, png, webp, gif)",
                ENTITY_NAME,
                "productimagerequired"
            );
        }
        if (isImage(detectedContentType) && !isValidImageStructure(content, detectedContentType)) {
            throw new BadRequestServiceException("Tệp ảnh bị lỗi hoặc không đúng cấu trúc", ENTITY_NAME, "invalidimagecontent");
        }

        String storedExtension = detectedContentType.equals(expectedContentType)
            ? extension
            : CONTENT_TYPE_EXTENSIONS.get(detectedContentType);
        return new ValidatedFile(content, detectedContentType, storedExtension, normalizedPurpose);
    }

    /** Lưu tệp đã qua {@link #validate}. */
    public FileUploadResponseDTO store(ValidatedFile file) {
        byte[] content = file.content();
        String storedFileName = UUID.randomUUID() + "." + file.extension();
        if (cloudinaryStorageService != null && cloudinaryStorageService.isConfigured()) {
            return cloudinaryStorageService.upload(content, storedFileName, file.contentType(), file.purpose());
        }
        Path storageDir = getStorageDir();
        try {
            Files.createDirectories(storageDir);
            Path targetPath = storageDir.resolve(storedFileName).normalize();
            if (!targetPath.startsWith(storageDir)) {
                throw new BadRequestServiceException("Tên tệp không hợp lệ", ENTITY_NAME, "invalidfilename");
            }
            Files.write(targetPath, content);
            return new FileUploadResponseDTO("/api/files/" + storedFileName, storedFileName, content.length);
        } catch (IOException ex) {
            throw new BadRequestServiceException("Không thể lưu tệp tải lên", ENTITY_NAME, "filestoreerror");
        }
    }

    public StoredFile load(String fileName) {
        if (StringUtils.isBlank(fileName) || fileName.contains("..") || !SAFE_FILENAME_PATTERN.matcher(fileName).matches()) {
            throw new ResourceNotFoundException("Không tìm thấy tệp");
        }
        Path storageDir = getStorageDir();
        Path targetPath = storageDir.resolve(fileName).normalize();
        if (!targetPath.startsWith(storageDir) || !Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
            throw new ResourceNotFoundException("Không tìm thấy tệp");
        }
        try {
            byte[] content = Files.readAllBytes(targetPath);
            String contentType = detectContentType(content, content.length);
            if (contentType == null) {
                String extension = extractExtension(fileName);
                contentType = extension != null ? EXTENSION_CONTENT_TYPES.get(extension) : null;
            }
            if (contentType == null) {
                contentType = Files.probeContentType(targetPath);
            }
            if (StringUtils.isBlank(contentType)) {
                contentType = "application/octet-stream";
            }
            return new StoredFile(content, contentType);
        } catch (IOException ex) {
            throw new ResourceNotFoundException("Không thể đọc tệp");
        }
    }

    private static boolean isImage(String contentType) {
        return contentType.startsWith("image/");
    }

    /** Cùng định dạng, hoặc đều là ảnh. */
    private static boolean isSameKind(String detectedContentType, String declaredContentType) {
        return detectedContentType.equals(declaredContentType) || (isImage(detectedContentType) && isImage(declaredContentType));
    }

    private String normalizeContentType(String contentType) {
        if (StringUtils.isBlank(contentType)) {
            return null;
        }
        String baseContentType = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if ("image/jpg".equals(baseContentType)) {
            return "image/jpeg";
        }
        return baseContentType;
    }

    private byte[] readAllUpToLimit(InputStream inputStream, long maxBytes) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long totalRead = 0;
        try {
            while (totalRead < maxBytes) {
                int toRead = (int) Math.min(buffer.length, maxBytes - totalRead);
                int read = inputStream.read(buffer, 0, toRead);
                if (read == -1) {
                    break;
                }
                output.write(buffer, 0, read);
                totalRead += read;
            }
            return output.toByteArray();
        } catch (IOException ex) {
            throw new BadRequestServiceException("Không thể đọc nội dung tệp tải lên", ENTITY_NAME, "filereaderror");
        }
    }

    private boolean isValidImageStructure(byte[] content, String detectedContentType) {
        if ("image/webp".equals(detectedContentType)) {
            return isValidWebpStructure(content);
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(content));
            return image != null && image.getWidth() > 0 && image.getHeight() > 0;
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    private boolean isValidWebpStructure(byte[] content) {
        if (content.length < 20) {
            return false;
        }
        long riffChunkSize = readUnsignedIntLE(content, 4);
        if (riffChunkSize < 12 || 8L + riffChunkSize > content.length) {
            return false;
        }
        String fourCc = new String(content, 12, 4, StandardCharsets.US_ASCII);
        long chunkSize = readUnsignedIntLE(content, 16);
        if (20L + chunkSize > 8L + riffChunkSize) {
            return false;
        }
        if ("VP8 ".equals(fourCc)) {
            if (chunkSize < 10) {
                return false;
            }
            boolean isKeyframe = (content[20] & 0x01) == 0;
            boolean validStartCode = (content[23] & 0xFF) == 0x9D && (content[24] & 0xFF) == 0x01 && (content[25] & 0xFF) == 0x2A;
            if (!isKeyframe || !validStartCode) {
                return false;
            }
            int width = ((content[26] & 0xFF) | ((content[27] & 0xFF) << 8)) & 0x3FFF;
            int height = ((content[28] & 0xFF) | ((content[29] & 0xFF) << 8)) & 0x3FFF;
            return width > 0 && height > 0;
        }
        if ("VP8L".equals(fourCc)) {
            if (chunkSize < 5 || (content[20] & 0xFF) != 0x2F) {
                return false;
            }
            long bits = readUnsignedIntLE(content, 21);
            int width = (int) (bits & 0x3FFF) + 1;
            int height = (int) ((bits >> 14) & 0x3FFF) + 1;
            return width > 0 && height > 0;
        }
        if ("VP8X".equals(fourCc)) {
            if (chunkSize != 10 || content.length < 30) {
                return false;
            }
            int widthMinusOne = (content[24] & 0xFF) | ((content[25] & 0xFF) << 8) | ((content[26] & 0xFF) << 16);
            int heightMinusOne = (content[27] & 0xFF) | ((content[28] & 0xFF) << 8) | ((content[29] & 0xFF) << 16);
            return widthMinusOne >= 0 && heightMinusOne >= 0 && 30L < 8L + riffChunkSize;
        }
        return false;
    }

    private long readUnsignedIntLE(byte[] bytes, int offset) {
        return (
            (long) (bytes[offset] & 0xFF) |
            ((long) (bytes[offset + 1] & 0xFF) << 8) |
            ((long) (bytes[offset + 2] & 0xFF) << 16) |
            ((long) (bytes[offset + 3] & 0xFF) << 24)
        );
    }

    private String detectContentType(byte[] bytes, int length) {
        if (bytes == null || length <= 0) {
            return null;
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (
            length >= 8 &&
            (bytes[0] & 0xFF) == 0x89 &&
            bytes[1] == 0x50 &&
            bytes[2] == 0x4E &&
            bytes[3] == 0x47 &&
            bytes[4] == 0x0D &&
            bytes[5] == 0x0A &&
            bytes[6] == 0x1A &&
            bytes[7] == 0x0A
        ) {
            return "image/png";
        }
        // JPEG: FF D8 FF
        if (length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        // GIF: GIF87a or GIF89a
        if (
            length >= 6 &&
            bytes[0] == 'G' &&
            bytes[1] == 'I' &&
            bytes[2] == 'F' &&
            bytes[3] == '8' &&
            (bytes[4] == '7' || bytes[4] == '9') &&
            bytes[5] == 'a'
        ) {
            return "image/gif";
        }
        // WebP: RIFF....WEBP
        if (
            length >= 12 &&
            bytes[0] == 'R' &&
            bytes[1] == 'I' &&
            bytes[2] == 'F' &&
            bytes[3] == 'F' &&
            bytes[8] == 'W' &&
            bytes[9] == 'E' &&
            bytes[10] == 'B' &&
            bytes[11] == 'P'
        ) {
            return "image/webp";
        }
        // PDF: %PDF-
        if (length >= 5 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-') {
            return "application/pdf";
        }
        return null;
    }

    private Path getStorageDir() {
        String configuredDir = applicationProperties.getFileStorage().getDir();
        String dir = StringUtils.isNotBlank(configuredDir) ? configuredDir : "./uploads";
        return Path.of(dir).toAbsolutePath().normalize();
    }

    private String extractExtension(String filename) {
        if (StringUtils.isBlank(filename)) {
            return null;
        }
        String cleanName = filename.replace("\\", "/");
        int lastSlash = cleanName.lastIndexOf('/');
        if (lastSlash >= 0) {
            cleanName = cleanName.substring(lastSlash + 1);
        }
        int lastDot = cleanName.lastIndexOf('.');
        if (lastDot <= 0 || lastDot == cleanName.length() - 1) {
            return null;
        }
        return cleanName
            .substring(lastDot + 1)
            .trim()
            .toLowerCase(Locale.ROOT);
    }

    public record StoredFile(byte[] content, String contentType) {}

    /** Tệp hợp lệ, với kiểu nội dung và đuôi tệp xác định từ nội dung thật. */
    public record ValidatedFile(byte[] content, String contentType, String extension, String purpose) {}
}
