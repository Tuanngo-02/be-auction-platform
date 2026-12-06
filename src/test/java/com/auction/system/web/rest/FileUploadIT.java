package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;

import com.auction.system.AuctionSystemApp;
import com.auction.system.config.ApplicationProperties;
import com.auction.system.config.AsyncSyncConfiguration;
import com.auction.system.config.DatabaseTestcontainer;
import com.auction.system.config.JacksonHibernateConfiguration;
import com.auction.system.config.RedisTestContainer;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import com.auction.system.web.rest.errors.MultipartExceptionHandler;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for {@link FileController} through a real embedded servlet container.
 */
@SpringBootTest(
    classes = {
        AuctionSystemApp.class,
        AsyncSyncConfiguration.class,
        JacksonHibernateConfiguration.class,
        DatabaseTestcontainer.class,
        RedisTestContainer.class,
    },
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "spring.servlet.multipart.max-file-size=15MB",
        "spring.servlet.multipart.max-request-size=16MB",
        "server.tomcat.max-swallow-size=25MB",
    }
)
class FileUploadIT {

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        RedisTestContainer.registerRedisProperties(registry);
    }

    private static final byte[] VALID_PNG_BYTES = createValidImageBytes("png");
    private static final byte[] VALID_JPEG_BYTES = createValidImageBytes("jpg");
    private static final byte[] VALID_GIF_BYTES = createValidImageBytes("gif");
    private static final byte[] VALID_WEBP_BYTES = new byte[] {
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
    private static final byte[] VALID_PDF_BYTES = "%PDF-1.4\n%test evidence\n".getBytes(StandardCharsets.UTF_8);

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private ObjectMapper om;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private ApplicationProperties applicationProperties;

    @TempDir
    Path tempDir;

    private HttpClient httpClient;
    private String originalStorageDir;
    private String sellerToken;
    private String bidderToken;

    @BeforeEach
    void setUp() {
        httpClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        originalStorageDir = applicationProperties.getFileStorage().getDir();
        applicationProperties.getFileStorage().setDir(tempDir.toAbsolutePath().toString());
        sellerToken = createToken("seller_upload_it", AuthoritiesConstants.SELLER);
        bidderToken = createToken("bidder_upload_it", AuthoritiesConstants.BIDDER);
    }

    @AfterEach
    void tearDown() {
        applicationProperties.getFileStorage().setDir(originalStorageDir);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadImageAndGetFilePublicly() throws Exception {
        HttpResponse<byte[]> uploadResponse = performMultipartUpload(
            sellerToken,
            "watch.png",
            MediaType.IMAGE_PNG_VALUE,
            VALID_PNG_BYTES,
            "PRODUCT_IMAGE"
        );

        assertThat(uploadResponse.statusCode()).isEqualTo(201);
        assertThat(uploadResponse.headers().firstValue("Content-Type").orElse("")).contains(MediaType.APPLICATION_JSON_VALUE);

        Map<String, Object> envelope = om.readValue(uploadResponse.body(), Map.class);
        assertThat(envelope.get("statusCode")).isEqualTo(201);
        assertThat(envelope.get("message")).isEqualTo("Created");

        Map<String, Object> data = (Map<String, Object>) envelope.get("data");
        String fileName = (String) data.get("fileName");
        String fileUrl = (String) data.get("fileUrl");

        assertThat(fileName).isNotBlank().endsWith(".png");
        assertThat(fileUrl).isEqualTo("/api/files/" + fileName);
        assertThat(((Number) data.get("size")).longValue()).isEqualTo(VALID_PNG_BYTES.length);

        HttpResponse<byte[]> downloadResponse = performGet(fileUrl);
        assertThat(downloadResponse.statusCode()).isEqualTo(200);
        assertThat(downloadResponse.headers().firstValue("Content-Type").orElse("")).startsWith(MediaType.IMAGE_PNG_VALUE);
        assertThat(downloadResponse.body()).isEqualTo(VALID_PNG_BYTES);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadPdfEvidenceByAuthenticatedBidder() throws Exception {
        HttpResponse<byte[]> uploadResponse = performMultipartUpload(
            bidderToken,
            "receipt.pdf",
            MediaType.APPLICATION_PDF_VALUE,
            VALID_PDF_BYTES,
            "EVIDENCE"
        );

        assertThat(uploadResponse.statusCode()).isEqualTo(201);

        Map<String, Object> envelope = om.readValue(uploadResponse.body(), Map.class);
        assertThat(envelope.get("statusCode")).isEqualTo(201);
        Map<String, Object> data = (Map<String, Object>) envelope.get("data");
        String fileName = (String) data.get("fileName");
        String fileUrl = (String) data.get("fileUrl");

        assertThat(fileName).endsWith(".pdf");
        assertThat(fileUrl).isEqualTo("/api/files/" + fileName);
        assertThat(((Number) data.get("size")).longValue()).isEqualTo(VALID_PDF_BYTES.length);

        HttpResponse<byte[]> downloadResponse = performGet(fileUrl);
        assertThat(downloadResponse.statusCode()).isEqualTo(200);
        assertThat(downloadResponse.headers().firstValue("Content-Type").orElse("")).startsWith(MediaType.APPLICATION_PDF_VALUE);
        assertThat(downloadResponse.body()).isEqualTo(VALID_PDF_BYTES);
    }

    @Test
    void uploadValidJpegWebpAndGifFilesReturnMatchingContentTypes() throws Exception {
        assertValidUploadAndDownload("photo.jpg", MediaType.IMAGE_JPEG_VALUE, VALID_JPEG_BYTES, ".jpg", MediaType.IMAGE_JPEG_VALUE);
        assertValidUploadAndDownload("photo.webp", "image/webp", VALID_WEBP_BYTES, ".webp", "image/webp");
        assertValidUploadAndDownload("anim.gif", MediaType.IMAGE_GIF_VALUE, VALID_GIF_BYTES, ".gif", MediaType.IMAGE_GIF_VALUE);
    }

    @Test
    void uploadPdfDisguisedAsPngReturnsBadRequest() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "fake.png",
            MediaType.IMAGE_PNG_VALUE,
            VALID_PDF_BYTES,
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void uploadPngDisguisedAsJpgReturnsBadRequest() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "fake.jpg",
            MediaType.IMAGE_JPEG_VALUE,
            VALID_PNG_BYTES,
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void uploadPlainTextDisguisedAsPngReturnsBadRequest() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "fake.png",
            MediaType.IMAGE_PNG_VALUE,
            "not-a-real-png-content".getBytes(StandardCharsets.UTF_8),
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void uploadTruncatedPngMissingIhdrReturnsBadRequest() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "truncated.png",
            MediaType.IMAGE_PNG_VALUE,
            TRUNCATED_PNG_BYTES,
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void uploadWithoutAuthenticationReturnsUnauthorized() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            null,
            "watch.jpg",
            MediaType.IMAGE_JPEG_VALUE,
            VALID_JPEG_BYTES,
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    void uploadUnsupportedExtensionReturnsBadRequest() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "script.exe",
            MediaType.APPLICATION_OCTET_STREAM_VALUE,
            "not-an-image".getBytes(StandardCharsets.UTF_8),
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void uploadInvalidPurposeReturnsBadRequest() throws Exception {
        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "photo.jpg",
            MediaType.IMAGE_JPEG_VALUE,
            VALID_JPEG_BYTES,
            "INVALID_PURPOSE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    void uploadFileExceedingServiceLimitReturnsBadRequest() throws Exception {
        byte[] oversized = new byte[10 * 1024 * 1024 + 1];
        System.arraycopy(VALID_JPEG_BYTES, 0, oversized, 0, VALID_JPEG_BYTES.length);

        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "large.jpg",
            MediaType.IMAGE_JPEG_VALUE,
            oversized,
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadFileExceedingServletMultipartLimitReturnsVietnameseBadRequest() throws Exception {
        byte[] oversizedForServlet = new byte[16 * 1024 * 1024 + 1024];
        System.arraycopy(VALID_JPEG_BYTES, 0, oversizedForServlet, 0, VALID_JPEG_BYTES.length);

        HttpResponse<byte[]> response = performMultipartUpload(
            sellerToken,
            "too-large-servlet.jpg",
            MediaType.IMAGE_JPEG_VALUE,
            oversizedForServlet,
            "PRODUCT_IMAGE"
        );

        assertThat(response.statusCode()).isEqualTo(400);
        Map<String, Object> body = om.readValue(response.body(), Map.class);
        assertThat(body.get("statusCode")).isEqualTo(400);
        assertThat(body.get("message")).isEqualTo(MultipartExceptionHandler.FILE_TOO_LARGE_MESSAGE);
    }

    @Test
    void getNonExistingFileReturnsNotFound() throws Exception {
        HttpResponse<byte[]> response = performGet("/api/files/nonexistent-file-id.png");
        assertThat(response.statusCode()).isEqualTo(404);
    }

    @SuppressWarnings("unchecked")
    private void assertValidUploadAndDownload(
        String originalName,
        String uploadContentType,
        byte[] content,
        String expectedSuffix,
        String expectedDownloadContentType
    ) throws Exception {
        HttpResponse<byte[]> uploadResponse = performMultipartUpload(
            sellerToken,
            originalName,
            uploadContentType,
            content,
            "PRODUCT_IMAGE"
        );

        assertThat(uploadResponse.statusCode()).isEqualTo(201);
        Map<String, Object> envelope = om.readValue(uploadResponse.body(), Map.class);
        Map<String, Object> data = (Map<String, Object>) envelope.get("data");
        String fileName = (String) data.get("fileName");
        String fileUrl = (String) data.get("fileUrl");
        assertThat(fileName).endsWith(expectedSuffix);

        HttpResponse<byte[]> downloadResponse = performGet(fileUrl);
        assertThat(downloadResponse.statusCode()).isEqualTo(200);
        assertThat(downloadResponse.headers().firstValue("Content-Type").orElse("")).startsWith(expectedDownloadContentType);
        assertThat(downloadResponse.body()).isEqualTo(content);
    }

    private HttpResponse<byte[]> performMultipartUpload(
        String bearerToken,
        String fileName,
        String contentType,
        byte[] fileContent,
        String purpose
    ) throws Exception {
        String boundary = "----TestBoundary" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (purpose != null) {
            body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.write("Content-Disposition: form-data; name=\"purpose\"\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(purpose.getBytes(StandardCharsets.UTF_8));
            body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        if (contentType != null) {
            body.write(("Content-Type: " + contentType + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(fileContent);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + port + "/api/files"))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        if (bearerToken != null) {
            requestBuilder.header("Authorization", "Bearer " + bearerToken);
        }
        return httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> performGet(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create("http://localhost:" + port + path))
            .GET()
            .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private String createToken(String subject, String authority) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuedAt(now)
            .expiresAt(now.plusSeconds(300))
            .subject(subject)
            .claim(SecurityUtils.AUTHORITIES_CLAIM, List.of(authority))
            .build();
        JwsHeader jwsHeader = JwsHeader.with(SecurityUtils.JWT_ALGORITHM).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(jwsHeader, claims)).getTokenValue();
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
