package com.auction.system.service.payment;

import com.auction.system.domain.WalletTransaction;
import org.springframework.stereotype.Component;

/**
 * Cổng thanh toán giả lập nội bộ. Trang thanh toán là màn hình FE {@code /app/wallet/sandbox/{ref}};
 * người dùng chọn Thành công / Thất bại / Hủy và FE gọi {@code POST /api/payment-gateway/sandbox/{ref}/complete},
 * đóng vai trò callback của cổng. Khi tích hợp cổng thật, thêm một {@link PaymentGateway} khác.
 */
@Component
public class SandboxPaymentGateway implements PaymentGateway {

    public static final String CODE = "SANDBOX";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String displayName() {
        return "Cổng Sandbox AuctionHub (giả lập)";
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public String createPaymentUrl(WalletTransaction topup) {
        return "/app/wallet/sandbox/" + topup.getReferenceCode();
    }
}
