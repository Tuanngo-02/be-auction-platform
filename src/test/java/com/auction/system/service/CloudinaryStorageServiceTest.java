package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.auction.system.config.ApplicationProperties;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class CloudinaryStorageServiceTest {

    @Test
    void isConfigured_shouldBeFalseWhenCredentialsMissing() {
        ApplicationProperties props = new ApplicationProperties();
        CloudinaryStorageService service = new CloudinaryStorageService(props);
        assertThat(service.isConfigured()).isFalse();

        props.getCloudinary().setCloudName("demo");
        props.getCloudinary().setApiKey("key");
        props.getCloudinary().setApiSecret("secret");
        assertThat(service.isConfigured()).isTrue();
    }

    @Test
    void resolveFolder_shouldMapPurposeToSubfolder() {
        ApplicationProperties props = new ApplicationProperties();
        CloudinaryStorageService service = new CloudinaryStorageService(props);
        assertThat(service.resolveFolder("auctionhub", "PRODUCT_IMAGE")).isEqualTo("auctionhub/products");
        assertThat(service.resolveFolder("auctionhub", "AVATAR")).isEqualTo("auctionhub/avatars");
        assertThat(service.resolveFolder("auctionhub", "EVIDENCE")).isEqualTo("auctionhub/evidences");
    }

    @Test
    void signParams_shouldGenerateExpectedSha1Signature() {
        ApplicationProperties props = new ApplicationProperties();
        CloudinaryStorageService service = new CloudinaryStorageService(props);
        TreeMap<String, String> params = new TreeMap<>();
        params.put("folder", "auctionhub/avatars");
        params.put("timestamp", "1700000000");
        params.put("upload_preset", "auction-system");

        String sig = service.signParams(params, "my-secret");
        assertThat(sig).hasSize(40).matches("^[0-9a-f]{40}$");
    }
}
