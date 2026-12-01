package com.auction.system.service.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;

/**
 * Payload webhook của SePay (https://developer.sepay.vn/vi/sepay-webhooks/tich-hop-webhook).
 *
 * @param id             mã giao dịch phía SePay (webhook gửi số, API v2 dùng UUID), giống nhau giữa các lần gửi lại
 * @param gateway        tên ngân hàng
 * @param transactionDate thời điểm giao dịch, dạng {@code yyyy-MM-dd HH:mm:ss} (giờ Việt Nam)
 * @param accountNumber  số tài khoản nhận
 * @param code           mã thanh toán SePay tách từ nội dung, {@code null} nếu không nhận diện được
 * @param content        nội dung chuyển khoản gốc
 * @param transferType   {@code in} (tiền vào) hoặc {@code out} (tiền ra)
 * @param transferAmount số tiền giao dịch (VND)
 * @param referenceCode  mã tham chiếu của ngân hàng
 * @param description    mô tả từ ngân hàng
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SepayWebhookDTO(
    String id,
    String gateway,
    String transactionDate,
    String accountNumber,
    String code,
    String content,
    String transferType,
    BigDecimal transferAmount,
    String referenceCode,
    String description
) {}
