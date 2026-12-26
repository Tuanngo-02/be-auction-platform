package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.service.AiImageCheckService;
import com.auction.system.service.BadRequestServiceException;
import com.auction.system.service.FileStorageService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

/**
 * Unit tests for the validate → AI check → store order in {@link FileController}.
 */
class FileControllerTest {

    @TempDir
    Path tempDir;

    private AiImageCheckService aiImageCheckService;
    private FileController controller;

    @BeforeEach
    void setUp() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getFileStorage().setDir(tempDir.toAbsolutePath().toString());
        aiImageCheckService = mock(AiImageCheckService.class);
        controller = new FileController(new FileStorageService(properties), aiImageCheckService);
    }

    @Test
    void invalidContentIsRejectedBeforeCallingAi() {
        byte[] avifLike = "\0\0\0\u0020ftypavif".getBytes(StandardCharsets.ISO_8859_1);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", avifLike);

        assertThatThrownBy(() -> controller.uploadFile(file, "PRODUCT_IMAGE"))
            .isInstanceOf(BadRequestServiceException.class)
            .extracting(ex -> ((BadRequestServiceException) ex).getErrorKey())
            .isEqualTo("invalidfilecontent");
        verifyNoInteractions(aiImageCheckService);
    }

    @Test
    void wrongExtensionIsSentToAiAndStoredWithRealFormat() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", png);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", png.toByteArray());
        when(aiImageCheckService.verifyProductImageBytesBeforeUpload(any(), any(), any())).thenReturn(
            new AiImageCheckService.AiCheckResult(true, false, 0.1, "Real", false)
        );

        var response = controller.uploadFile(file, "PRODUCT_IMAGE");

        verify(aiImageCheckService).verifyProductImageBytesBeforeUpload(eq("photo.jpg"), eq("image/png"), any());
        assertThat(response.getBody().getData().getFileName()).endsWith(".png");
    }
}
