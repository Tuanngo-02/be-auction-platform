package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;

class LambdaUrlSignerTest {

    private static final URI LAMBDA_URL = URI.create("https://abc123xyz.lambda-url.ap-southeast-1.on.aws/predict");

    private final LambdaUrlSigner signer = new LambdaUrlSigner(() ->
        StaticCredentialsProvider.create(AwsSessionCredentials.create("AKIDEXAMPLE", "secretKeyExample", "sessionTokenExample"))
    );

    @Test
    void lambdaUrlRegionDetectsOnlyHttpsFunctionUrls() {
        assertThat(LambdaUrlSigner.lambdaUrlRegion(LAMBDA_URL)).contains("ap-southeast-1");
        assertThat(LambdaUrlSigner.lambdaUrlRegion(URI.create("https://ABC.lambda-url.us-east-1.on.aws"))).contains("us-east-1");

        assertThat(LambdaUrlSigner.lambdaUrlRegion(URI.create("http://localhost:8000/predict"))).isEmpty();
        assertThat(LambdaUrlSigner.lambdaUrlRegion(URI.create("http://abc.lambda-url.ap-southeast-1.on.aws/predict"))).isEmpty();
        assertThat(LambdaUrlSigner.lambdaUrlRegion(URI.create("https://lambda-url.ap-southeast-1.on.aws.evil.com/x"))).isEmpty();
        assertThat(LambdaUrlSigner.lambdaUrlRegion(URI.create("https://api.example.com/predict"))).isEmpty();
        assertThat(LambdaUrlSigner.lambdaUrlRegion(null)).isEmpty();
    }

    @Test
    void nonLambdaUrlIsLeftUnsigned() {
        URI uri = URI.create("http://localhost:8000/predict");
        HttpRequest request = signer
            .sign(
                HttpRequest.newBuilder().uri(uri).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.noBody()),
                uri,
                "POST",
                Map.of("Content-Type", "application/json"),
                new byte[0]
            )
            .build();

        assertThat(request.headers().map()).containsOnlyKeys("Content-Type");
    }

    @Test
    void lambdaUrlGetsSigV4HeadersForLambdaService() {
        byte[] body = "{\"imageUrl\":\"https://res.cloudinary.com/x.jpg\"}".getBytes(StandardCharsets.UTF_8);

        HttpRequest request = signer
            .sign(
                HttpRequest.newBuilder()
                    .uri(LAMBDA_URL)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)),
                LAMBDA_URL,
                "POST",
                Map.of("Content-Type", "application/json"),
                body
            )
            .build();

        String authorization = request.headers().firstValue("Authorization").orElseThrow();
        assertThat(authorization)
            .startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/")
            .contains("/ap-southeast-1/lambda/aws4_request")
            .contains("SignedHeaders=")
            .contains("content-type")
            .contains("host")
            .contains("x-amz-date")
            .contains("Signature=");
        assertThat(request.headers().firstValue("X-Amz-Date")).isPresent();
        assertThat(request.headers().firstValue("X-Amz-Security-Token")).contains("sessionTokenExample");
        // Host do HttpClient tự đặt; Content-Type không bị thêm lần hai
        assertThat(request.headers().allValues("Host")).isEmpty();
        assertThat(request.headers().allValues("Content-Type")).containsExactly("application/json");
    }

    @Test
    void signatureCoversTheBody() {
        String first = authorizationFor("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
        String second = authorizationFor("{\"a\":2}".getBytes(StandardCharsets.UTF_8));

        assertThat(signatureOf(first)).isNotEqualTo(signatureOf(second));
    }

    @Test
    void getWithoutBodyIsSigned() {
        URI uri = URI.create("https://abc123xyz.lambda-url.ap-southeast-1.on.aws/health");
        HttpRequest request = signer.sign(HttpRequest.newBuilder().uri(uri).GET(), uri, "GET", Map.of(), null).build();

        assertThat(request.headers().firstValue("Authorization")).hasValueSatisfying(value ->
            assertThat(value).startsWith("AWS4-HMAC-SHA256 ")
        );
    }

    private String authorizationFor(byte[] body) {
        return signer
            .sign(
                HttpRequest.newBuilder().uri(LAMBDA_URL).POST(HttpRequest.BodyPublishers.ofByteArray(body)),
                LAMBDA_URL,
                "POST",
                Map.of(),
                body
            )
            .build()
            .headers()
            .firstValue("Authorization")
            .orElseThrow();
    }

    private static String signatureOf(String authorization) {
        return authorization.substring(authorization.indexOf("Signature=") + "Signature=".length());
    }
}
