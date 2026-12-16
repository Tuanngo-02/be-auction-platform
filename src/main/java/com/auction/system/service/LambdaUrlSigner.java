package com.auction.system.service;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.http.ContentStreamProvider;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.http.auth.spi.signer.SignedRequest;

/**
 * Ký SigV4 (service {@code lambda}) cho request gửi tới AWS Lambda Function URL có Auth type {@code AWS_IAM}.
 * <p>
 * Chỉ ký khi host có dạng {@code <id>.lambda-url.<region>.on.aws}; URL khác (vd. {@code http://localhost:8000} khi dev)
 * được giữ nguyên, không cần cấu hình gì thêm. Credentials lấy theo chuỗi mặc định của AWS SDK: trên ECS là task role
 * ({@code ah-prod-api-task}), nên không cần access key.
 */
public final class LambdaUrlSigner {

    private static final Pattern LAMBDA_URL_HOST = Pattern.compile("^[a-z0-9]+\\.lambda-url\\.([a-z0-9-]+)\\.on\\.aws$");

    /** Header do java.net.http tự đặt, không được phép gán tay (Host vẫn được ký, HttpClient gửi đúng giá trị từ URI). */
    private static final Set<String> CLIENT_MANAGED_HEADERS = Set.of("host", "content-length", "connection", "expect", "upgrade");

    private static final LambdaUrlSigner DEFAULT = new LambdaUrlSigner(new LazyDefaultCredentials());

    private final Supplier<AwsCredentialsProvider> credentialsProvider;
    private final AwsV4HttpSigner signer = AwsV4HttpSigner.create();

    LambdaUrlSigner(Supplier<AwsCredentialsProvider> credentialsProvider) {
        this.credentialsProvider = credentialsProvider;
    }

    /** Bộ ký dùng credentials mặc định của môi trường (ECS task role, biến môi trường, ~/.aws...). */
    public static LambdaUrlSigner withDefaultCredentials() {
        return DEFAULT;
    }

    /** Region của Lambda Function URL, rỗng nếu URI không phải Function URL. */
    static Optional<String> lambdaUrlRegion(URI uri) {
        if (uri == null || uri.getHost() == null || !"https".equalsIgnoreCase(uri.getScheme())) {
            return Optional.empty();
        }
        Matcher matcher = LAMBDA_URL_HOST.matcher(uri.getHost().toLowerCase(Locale.ROOT));
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /**
     * Thêm header chữ ký (Authorization, X-Amz-Date, X-Amz-Security-Token...) vào {@code builder} nếu {@code uri} là Lambda
     * Function URL. {@code headers} là các header đã đặt trên builder và cần được ký (vd. Content-Type); {@code body} phải
     * đúng là dữ liệu sẽ gửi đi ({@code null} khi không có body).
     */
    public HttpRequest.Builder sign(HttpRequest.Builder builder, URI uri, String method, Map<String, String> headers, byte[] body) {
        Optional<String> region = lambdaUrlRegion(uri);
        if (region.isEmpty()) {
            return builder;
        }

        SdkHttpRequest.Builder unsigned = SdkHttpRequest.builder().uri(uri).method(SdkHttpMethod.fromValue(method));
        Set<String> alreadySet = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        headers.forEach((name, value) -> {
            unsigned.putHeader(name, value);
            alreadySet.add(name);
        });

        SignedRequest signed = signer.sign(r -> {
            r.identity(credentialsProvider.get().resolveCredentials())
                .request(unsigned.build())
                .putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, "lambda")
                .putProperty(AwsV4HttpSigner.REGION_NAME, region.orElseThrow());
            if (body != null) {
                r.payload(ContentStreamProvider.fromByteArrayUnsafe(body));
            }
        });

        for (Map.Entry<String, List<String>> header : signed.request().headers().entrySet()) {
            String name = header.getKey();
            if (alreadySet.contains(name) || CLIENT_MANAGED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            header.getValue().forEach(value -> builder.header(name, value));
        }
        return builder;
    }

    /** Chỉ dựng chuỗi credentials khi thật sự cần ký, để chạy local với localhost không đụng tới AWS. */
    private static final class LazyDefaultCredentials implements Supplier<AwsCredentialsProvider> {

        private volatile AwsCredentialsProvider provider;

        @Override
        public AwsCredentialsProvider get() {
            AwsCredentialsProvider current = provider;
            if (current == null) {
                synchronized (this) {
                    current = provider;
                    if (current == null) {
                        current = DefaultCredentialsProvider.builder().build();
                        provider = current;
                    }
                }
            }
            return current;
        }
    }
}
