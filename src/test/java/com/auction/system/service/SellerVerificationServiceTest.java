package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class SellerVerificationServiceTest {

    @Test
    void identifiesImageByItsContents() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var file = new MockMultipartFile("front", "front.png", "application/octet-stream", bytes.toByteArray());

        var image = SellerVerificationService.readImage(file);

        assertThat(image.mediaType()).isEqualTo("image/png");
        assertThat(image.bytes()).isEqualTo(bytes.toByteArray());
    }

    @Test
    void rejectsContentThatOnlyClaimsToBeAnImage() {
        var file = new MockMultipartFile("front", "front.png", "image/png", new byte[] { 1, 2, 3 });

        assertThatThrownBy(() -> SellerVerificationService.readImage(file)).isInstanceOf(BadRequestServiceException.class);
    }
}
