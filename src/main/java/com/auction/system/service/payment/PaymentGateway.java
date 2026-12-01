package com.auction.system.service.payment;

import com.auction.system.domain.WalletTransaction;
import java.util.Map;

/**
 * Cổng thanh toán dùng cho nạp tiền vào ví. Mỗi cổng (Sandbox nội bộ, VNPay, MoMo…) là một bean
 * cài đặt interface này; {@code WalletService} chọn cổng theo {@link #code()}.
 * <p>
 * Quy ước: số dư chỉ được cộng khi cổng xác nhận thành công qua callback/IPN phía backend,
 * client không bao giờ tự cộng số dư.
 */
public interface PaymentGateway {
    /** Mã cổng lưu vào {@code wallet_transaction.gateway}, ví dụ SANDBOX, VNPAY. */
    String code();

    /** Tên hiển thị cho người dùng. */
    String displayName();

    /** Cổng đã sẵn sàng nhận giao dịch thật hay chưa. */
    boolean isEnabled();

    /** URL chuyển người dùng sang trang thanh toán của cổng cho giao dịch nạp tiền đang chờ. */
    String createPaymentUrl(WalletTransaction topup);

    /**
     * Thông tin người dùng cần để thanh toán giao dịch đang chờ (ví dụ số tài khoản, nội dung chuyển khoản, QR).
     * {@code null} nếu cổng tự chuyển hướng sang trang thanh toán riêng.
     */
    default Map<String, Object> paymentInstructions(WalletTransaction topup) {
        return null;
    }
}
