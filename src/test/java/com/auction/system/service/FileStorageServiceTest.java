package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.service.dto.FileUploadResponseDTO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for {@link FileStorageService}.
 */
class FileStorageServiceTest {

    private static final byte[] PNG_BYTES = createValidImageBytes("png");
    private static final byte[] JPEG_BYTES = createValidImageBytes("jpg");
    private static final byte[] GIF_BYTES = createValidImageBytes("gif");
    private static final byte[] WEBP_BYTES = new byte[] {
        'R',
        'I',
        'F',
        'F',
        0x24,
        0x00,
        0x00,
        0x00,
        'W',
        'E',
        'B',
        'P',
        'V',
        'P',
        '8',
        ' ',
        0x18,
        0x00,
        0x00,
        0x00,
        0x30,
        0x01,
        0x00,
        (byte) 0x9D,
        0x01,
        0x2A,
        0x01,
        0x00,
        0x01,
        0x00,
        0x02,
        0x00,
        0x34,
        0x25,
        (byte) 0xA4,
        0x00,
        0x03,
        0x70,
        0x00,
        (byte) 0xFE,
        (byte) 0xFB,
        (byte) 0x94,
        0x00,
        0x00,
    };
    private static final byte[] TRUNCATED_PNG_BYTES = new byte[] {
        (byte) 0x89,
        0x50,
        0x4E,
        0x47,
        0x0D,
        0x0A,
        0x1A,
        0x0A,
        0x01,
        0x02,
        0x03,
    };
    private static final byte[] TRUNCATED_WEBP_BYTES = new byte[] {
        'R',
        'I',
        'F',
        'F',
        0x24,
        0x00,
        0x00,
        0x00,
        'W',
        'E',
        'B',
        'P',
        'V',
        'P',
        '8',
        ' ',
    };
    private static final byte[] PDF_BYTES = "%PDF-1.4\n%sample\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path tempDir;

    private FileStorageService fileStorageService;

    @BeforeEach
    void setUp() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getFileStorage().setDir(tempDir.toAbsolutePath().toString());
        fileStorageService = new FileStorageService(properties);
    }

    @Test
    void storeAndLoadValidSupportedFormats() {
        assertStoreAndLoad("image.png", "image/png", PNG_BYTES, ".png", "image/png", "PRODUCT_IMAGE");
        assertStoreAndLoad("photo.jpg", "image/jpeg", JPEG_BYTES, ".jpg", "image/jpeg", "PRODUCT_IMAGE");
        assertStoreAndLoad("photo.jpeg", "image/jpg", JPEG_BYTES, ".jpeg", "image/jpeg", "PRODUCT_IMAGE");
        assertStoreAndLoad("banner.webp", "image/webp", WEBP_BYTES, ".webp", "image/webp", "PRODUCT_IMAGE");
        assertStoreAndLoad("anim.gif", "image/gif", GIF_BYTES, ".gif", "image/gif", "PRODUCT_IMAGE");
        assertStoreAndLoad("doc.pdf", "application/pdf", PDF_BYTES, ".pdf", "application/pdf", "EVIDENCE");
    }

    @Test
    void storeAcceptsOctetStreamWhenActualContentMatchesExtension() {
        FileUploadResponseDTO uploaded = fileStorageService.store(
            "watch.png",
            "application/octet-stream",
            PNG_BYTES.length,
            new ByteArrayInputStream(PNG_BYTES),
            "PRODUCT_IMAGE"
        );

        assertThat(uploaded.getFileName()).endsWith(".png");
        FileStorageService.StoredFile loaded = fileStorageService.load(uploaded.getFileName());
        assertThat(loaded.contentType()).isEqualTo("image/png");
        assertThat(loaded.content()).isEqualTo(PNG_BYTES);
    }

    @Test
    void storeAcceptsImageWithWrongImageExtensionAndSavesRealExtension() {
        assertStoreAndLoad("swan.jpg", "image/jpeg", WEBP_BYTES, ".webp", "image/webp", "PRODUCT_IMAGE");
        assertStoreAndLoad("photo.png", "image/png", JPEG_BYTES, ".jpg", "image/jpeg", "AVATAR");
    }

    @Test
    void storeRejectsPdfAsProductImage() {
        assertThatThrownBy(() ->
            fileStorageService.store("doc.pdf", "application/pdf", PDF_BYTES.length, new ByteArrayInputStream(PDF_BYTES), "PRODUCT_IMAGE")
        )
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("productimagerequired");
    }

    @Test
    void storeRejectsPdfDisguisedWithPngExtensionAndWritesNothing() throws Exception {
        assertThatThrownBy(() ->
            fileStorageService.store("disguised.png", "image/png", PDF_BYTES.length, new ByteArrayInputStream(PDF_BYTES), "PRODUCT_IMAGE")
        )
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("filetypecontentmismatch");

        try (var stream = Files.list(tempDir)) {
            assertThat(stream.count()).isZero();
        }
    }

    @Test
    void storeRejectsUnrecognizedFileContent() {
        byte[] plainText = "plain text pretending to be png".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() ->
            fileStorageService.store("fake.png", "image/png", plainText.length, new ByteArrayInputStream(plainText), "PRODUCT_IMAGE")
        )
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("invalidfilecontent");
    }

    @Test
    void storeRejectsClientContentTypeMismatchingActualContent() {
        assertThatThrownBy(() ->
            fileStorageService.store("watch.png", "application/pdf", PNG_BYTES.length, new ByteArrayInputStream(PNG_BYTES), "PRODUCT_IMAGE")
        )
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("contenttypemismatch");
    }

    @Test
    void storeRejectsEmptyOversizedInvalidPurposeAndUnsupportedExtension() {
        assertThatThrownBy(() ->
            fileStorageService.store("empty.png", "image/png", 0, new ByteArrayInputStream(new byte[0]), "PRODUCT_IMAGE")
        ).isInstanceOf(BadRequestServiceException.class);

        assertThatThrownBy(() ->
            fileStorageService.store("huge.png", "image/png", 10L * 1024 * 1024 + 1, new ByteArrayInputStream(PNG_BYTES), "PRODUCT_IMAGE")
        ).isInstanceOf(BadRequestServiceException.class);

        assertThatThrownBy(() ->
            fileStorageService.store("watch.png", "image/png", PNG_BYTES.length, new ByteArrayInputStream(PNG_BYTES), "OTHER")
        ).isInstanceOf(BadRequestServiceException.class);

        assertThatThrownBy(() ->
            fileStorageService.store(
                "script.sh",
                "text/plain",
                4,
                new ByteArrayInputStream("echo".getBytes(StandardCharsets.UTF_8)),
                "PRODUCT_IMAGE"
            )
        ).isInstanceOf(BadRequestServiceException.class);
    }

    @Test
    void storeRejectsTruncatedPngMissingIhdrAndWritesNothing() throws Exception {
        assertThatThrownBy(() ->
            fileStorageService.store(
                "truncated.png",
                "image/png",
                TRUNCATED_PNG_BYTES.length,
                new ByteArrayInputStream(TRUNCATED_PNG_BYTES),
                "PRODUCT_IMAGE"
            )
        )
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("invalidimagecontent");

        try (var stream = Files.list(tempDir)) {
            assertThat(stream.count()).isZero();
        }
    }

    @Test
    void storeRejectsTruncatedWebpAndWritesNothing() throws Exception {
        assertThatThrownBy(() ->
            fileStorageService.store(
                "truncated.webp",
                "image/webp",
                TRUNCATED_WEBP_BYTES.length,
                new ByteArrayInputStream(TRUNCATED_WEBP_BYTES),
                "PRODUCT_IMAGE"
            )
        )
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("invalidimagecontent");

        try (var stream = Files.list(tempDir)) {
            assertThat(stream.count()).isZero();
        }
    }

    @Test
    void loadRejectsPathTraversalAndMissingFile() {
        assertThatThrownBy(() -> fileStorageService.load("../secret.png")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> fileStorageService.load("missing.png")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void loadDetectsActualContentTypeFromStoredBytes() throws Exception {
        Path rawPdfWithPngName = tempDir.resolve("legacy-file.png");
        Files.write(rawPdfWithPngName, PDF_BYTES);

        FileStorageService.StoredFile loaded = fileStorageService.load("legacy-file.png");
        assertThat(loaded.contentType()).isEqualTo("application/pdf");
        assertThat(loaded.content()).isEqualTo(PDF_BYTES);
    }

    private void assertStoreAndLoad(
        String originalName,
        String clientContentType,
        byte[] content,
        String expectedSuffix,
        String expectedContentType,
        String purpose
    ) {
        FileUploadResponseDTO uploaded = fileStorageService.store(
            originalName,
            clientContentType,
            content.length,
            new ByteArrayInputStream(content),
            purpose
        );

        assertThat(uploaded.getFileName()).endsWith(expectedSuffix);
        assertThat(uploaded.getFileUrl()).isEqualTo("/api/files/" + uploaded.getFileName());
        assertThat(uploaded.getSize()).isEqualTo(content.length);

        FileStorageService.StoredFile loaded = fileStorageService.load(uploaded.getFileName());
        assertThat(loaded.contentType()).isEqualTo(expectedContentType);
        assertThat(loaded.content()).isEqualTo(content);
    }

    private static byte[] createValidImageBytes(String formatName) {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xFF336699);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            boolean written = ImageIO.write(image, formatName, output);
            if (!written) {
                throw new IllegalStateException("No ImageIO writer for format: " + formatName);
            }
            return output.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
