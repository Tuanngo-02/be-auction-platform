package com.auction.system.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties specific to Auction System.
 * <p>
 * Properties are configured in the {@code application.yml} file.
 * See {@link tech.jhipster.config.JHipsterProperties} for a good example.
 */
@ConfigurationProperties(prefix = "application", ignoreUnknownFields = false)
public class ApplicationProperties {

    private final Liquibase liquibase = new Liquibase();

    private final FileStorage fileStorage = new FileStorage();

    private final Cloudinary cloudinary = new Cloudinary();

    private final AiImage aiImage = new AiImage();

    private final Popularity popularity = new Popularity();

    private final AiRecommend aiRecommend = new AiRecommend();

    private final Cf cf = new Cf();

    private final Captcha captcha = new Captcha();

    // jhipster-needle-application-properties-property

    public Liquibase getLiquibase() {
        return liquibase;
    }

    public FileStorage getFileStorage() {
        return fileStorage;
    }

    public Cloudinary getCloudinary() {
        return cloudinary;
    }

    public AiImage getAiImage() {
        return aiImage;
    }

    public Popularity getPopularity() {
        return popularity;
    }

    public AiRecommend getAiRecommend() {
        return aiRecommend;
    }

    public Cf getCf() {
        return cf;
    }

    public Captcha getCaptcha() {
        return captcha;
    }

    // jhipster-needle-application-properties-property-getter

    public static class Liquibase {

        private Boolean asyncStart = true;

        public Boolean getAsyncStart() {
            return asyncStart;
        }

        public void setAsyncStart(Boolean asyncStart) {
            this.asyncStart = asyncStart;
        }
    }

    public static class FileStorage {

        private String dir = "./uploads";

        public String getDir() {
            return dir;
        }

        public void setDir(String dir) {
            this.dir = dir;
        }
    }

    public static class Cloudinary {

        private String cloudName = "";
        private String apiKey = "";
        private String apiSecret = "";
        private String uploadPreset = "auction-system";
        private String folderPrefix = "auctionhub";

        public String getCloudName() {
            return cloudName;
        }

        public void setCloudName(String cloudName) {
            this.cloudName = cloudName;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getApiSecret() {
            return apiSecret;
        }

        public void setApiSecret(String apiSecret) {
            this.apiSecret = apiSecret;
        }

        public String getUploadPreset() {
            return uploadPreset;
        }

        public void setUploadPreset(String uploadPreset) {
            this.uploadPreset = uploadPreset;
        }

        public String getFolderPrefix() {
            return folderPrefix;
        }

        public void setFolderPrefix(String folderPrefix) {
            this.folderPrefix = folderPrefix;
        }
    }

    public static class AiImage {

        private boolean enabled = false;
        private String serviceUrl = "http://localhost:8000";
        private double threshold = 0.85;
        private double reviewThreshold = 0.60;
        private long timeoutMs = 15000L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getServiceUrl() {
            return serviceUrl;
        }

        public void setServiceUrl(String serviceUrl) {
            this.serviceUrl = serviceUrl;
        }

        public double getThreshold() {
            return threshold;
        }

        public void setThreshold(double threshold) {
            this.threshold = threshold;
        }

        public double getReviewThreshold() {
            return reviewThreshold;
        }

        public void setReviewThreshold(double reviewThreshold) {
            this.reviewThreshold = reviewThreshold;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    /** Tham số chạy nền của "Phiên hot"; trọng số công thức nằm trong bảng system_configuration. */
    public static class Popularity {

        private long refreshMs = 300000L;

        public long getRefreshMs() {
            return refreshMs;
        }

        public void setRefreshMs(long refreshMs) {
            this.refreshMs = refreshMs;
        }
    }

    /** Kết nối ai-recommend-service (vector nội dung cho "Phiên tương tự"). */
    public static class AiRecommend {

        private boolean enabled = false;
        private String serviceUrl = "http://localhost:8001";
        private long timeoutMs = 10000L;
        private long syncMs = 120000L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getServiceUrl() {
            return serviceUrl;
        }

        public void setServiceUrl(String serviceUrl) {
            this.serviceUrl = serviceUrl;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public long getSyncMs() {
            return syncMs;
        }

        public void setSyncMs(long syncMs) {
            this.syncMs = syncMs;
        }
    }

    // jhipster-needle-application-properties-property-class

    /** Tham số chạy nền của "Người xem phiên này cũng quan tâm"; tham số công thức nằm trong system_configuration. */
    public static class Cf {

        private long refreshMs = 900000L;

        public long getRefreshMs() {
            return refreshMs;
        }

        public void setRefreshMs(long refreshMs) {
            this.refreshMs = refreshMs;
        }

        /** Chu kỳ tính lại liên kết danh mục (khám phá trong "Dành cho bạn"). */
        private long categoryRefreshMs = 3600000L;

        public long getCategoryRefreshMs() {
            return categoryRefreshMs;
        }

        public void setCategoryRefreshMs(long categoryRefreshMs) {
            this.categoryRefreshMs = categoryRefreshMs;
        }
    }

    /** Cloudflare Turnstile cho đăng nhập / đăng ký / quên mật khẩu (xem CaptchaVerifier). */
    public static class Captcha {

        private boolean enabled = false;
        private String secretKey = "";
        private String verifyUrl = "https://challenges.cloudflare.com/turnstile/v0/siteverify";
        private long timeoutMs = 3000;
        /** true = Cloudflare không phản hồi thì vẫn cho qua (ghi WARN); false = từ chối. */
        private boolean failOpen = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public String getVerifyUrl() {
            return verifyUrl;
        }

        public void setVerifyUrl(String verifyUrl) {
            this.verifyUrl = verifyUrl;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public boolean isFailOpen() {
            return failOpen;
        }

        public void setFailOpen(boolean failOpen) {
            this.failOpen = failOpen;
        }
    }
}
