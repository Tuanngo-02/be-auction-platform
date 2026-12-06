package com.auction.system.service.payment;

import com.auction.system.domain.WalletTransaction;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Nạp tiền bằng chuyển khoản ngân hàng qua SePay (https://developer.sepay.vn/vi/sepay-webhooks).
 * <p>
 * Người dùng chuyển khoản tới tài khoản nhận với nội dung là mã nạp {@code NAPxxxxxxxx}. SePay nhận diện mã theo
 * "Cấu trúc mã thanh toán" (tiền tố NAP, hậu tố 6–8 ký tự số và chữ) rồi gọi webhook
 * {@code POST /api/payment-gateway/sepay/webhook} với header {@code Authorization: Apikey <SEPAY_WEBHOOK_API_KEY>}.
 * <p>
 * Cấu hình lấy từ biến môi trường / file .env: {@code SEPAY_WEBHOOK_API_KEY}, {@code SEPAY_BANK_ACCOUNT},
 * {@code SEPAY_BANK_NAME}, {@code SEPAY_ACCOUNT_NAME}. Cổng chỉ bật khi đủ cả bốn giá trị.
 */
@Component
public class SepayPaymentGateway implements PaymentGateway {

    public static final String CODE = "SEPAY";
    private static final String QR_BASE_URL = "https://qr.sepay.vn/img";
    private static final String APIKEY_SCHEME = "Apikey ";

    private final String webhookApiKey;
    private final String bankAccount;
    private final String bankName;
    private final String accountName;
    private final boolean simulatorEnabled;

    public SepayPaymentGateway(
        @Value("${SEPAY_WEBHOOK_API_KEY:}") String webhookApiKey,
        @Value("${SEPAY_BANK_ACCOUNT:}") String bankAccount,
        @Value("${SEPAY_BANK_NAME:}") String bankName,
        @Value("${SEPAY_ACCOUNT_NAME:}") String accountName,
        @Value("${sepay.simulator-enabled:false}") boolean simulatorEnabled
    ) {
        this.webhookApiKey = StringUtils.trimToEmpty(webhookApiKey);
        this.bankAccount = StringUtils.trimToEmpty(bankAccount);
        this.bankName = StringUtils.trimToEmpty(bankName);
        this.accountName = StringUtils.trimToEmpty(accountName);
        this.simulatorEnabled = simulatorEnabled;
    }

    /**
     * Nút "Giả lập đã chuyển khoản" cho môi trường dev/test ({@code sepay.simulator-enabled=true}, bật sẵn ở profile dev).
     * Luôn tắt ở production để không ai tự cộng tiền được.
     */
    public boolean isSimulatorEnabled() {
        return simulatorEnabled;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "Chuyển khoản ngân hàng (SePay)";
    }

    @Override
    public boolean isEnabled() {
        return !webhookApiKey.isEmpty() && !bankAccount.isEmpty() && !bankName.isEmpty() && !accountName.isEmpty();
    }

    @Override
    public String createPaymentUrl(WalletTransaction topup) {
        return "/app/wallet/sepay/" + topup.getReferenceCode();
    }

    @Override
    public Map<String, Object> paymentInstructions(WalletTransaction topup) {
        long amount = topup.getAmount().longValue();
        String content = topup.getReferenceCode();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("bankName", bankName);
        info.put("accountNumber", bankAccount);
        info.put("accountName", accountName);
        info.put("amount", amount);
        info.put("transferContent", content);
        info.put("simulatorEnabled", simulatorEnabled);
        info.put(
            "qrUrl",
            QR_BASE_URL + "?acc=" + encode(bankAccount) + "&bank=" + encode(bankName) + "&amount=" + amount + "&des=" + encode(content)
        );
        return info;
    }

    /** Kiểm tra header {@code Authorization: Apikey <key>} của webhook (so sánh thời gian hằng). */
    public boolean isValidWebhookAuthorization(String authorizationHeader) {
        if (webhookApiKey.isEmpty() || authorizationHeader == null || !authorizationHeader.startsWith(APIKEY_SCHEME)) {
            return false;
        }
        String provided = authorizationHeader.substring(APIKEY_SCHEME.length()).trim();
        return MessageDigest.isEqual(provided.getBytes(StandardCharsets.UTF_8), webhookApiKey.getBytes(StandardCharsets.UTF_8));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
