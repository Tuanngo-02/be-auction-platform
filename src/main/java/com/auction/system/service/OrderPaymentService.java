package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PayWinningAuctionRequestDTO;
import com.auction.system.service.payment.PaymentGateway;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tech.jhipster.config.JHipsterConstants;

@Service
@Transactional
public class OrderPaymentService {

    private static final Logger LOG = LoggerFactory.getLogger(OrderPaymentService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ENTITY_NAME = "payment";
    private static final String STATUS_PAID = "PAID";
    private static final String STATUS_UNPAID = "UNPAID";
    private static final String ORDER_PENDING_PAYMENT = "PENDING_PAYMENT";
    private static final String ORDER_AWAITTING_DELIVERY = "AWAITTING DELIVERY";
    private static final String OTP_TYPE_PREFIX = "ORDER_PAYMENT_";

    private final AuctionOrderRepository orderRepository;
    private final AuctionRepository auctionRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final DepositRepository depositRepository;
    private final PaymentRepository paymentRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final AddressRepository addressRepository;
    private final UserRepository userRepository;
    private final OtpVerificationRepository otpVerificationRepository;
    private final MailService mailService;
    private final ShipmentRepository shipmentRepository;
    private final Map<String, PaymentGateway> gateways;
    private final String mailUsername;
    private final OtpAttemptGuard otpAttemptGuard;
    private final Environment environment;

    public OrderPaymentService(
        AuctionOrderRepository orderRepository,
        AuctionRepository auctionRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        DepositRepository depositRepository,
        PaymentRepository paymentRepository,
        WalletRepository walletRepository,
        WalletTransactionRepository walletTransactionRepository,
        ProductRepository productRepository,
        ProductImageRepository productImageRepository,
        AddressRepository addressRepository,
        UserRepository userRepository,
        OtpVerificationRepository otpVerificationRepository,
        MailService mailService,
        ShipmentRepository shipmentRepository,
        List<PaymentGateway> gatewayList,
        @Value("${spring.mail.username:}") String mailUsername,
        OtpAttemptGuard otpAttemptGuard,
        Environment environment
    ) {
        this.orderRepository = orderRepository;
        this.auctionRepository = auctionRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.depositRepository = depositRepository;
        this.paymentRepository = paymentRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.addressRepository = addressRepository;
        this.userRepository = userRepository;
        this.otpVerificationRepository = otpVerificationRepository;
        this.mailService = mailService;
        this.shipmentRepository = shipmentRepository;
        this.gateways =
            gatewayList == null
                ? Map.of()
                : gatewayList.stream().collect(Collectors.toMap(PaymentGateway::code, g -> g, (a, b) -> a, LinkedHashMap::new));
        this.mailUsername = mailUsername;
        this.otpAttemptGuard = otpAttemptGuard;
        this.environment = environment;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getPaymentSummary(Long orderId) {
        User bidder = getCurrentUser();
        OrderContext ctx = loadAndVerifyWinnerOrder(orderId, bidder.getId());

        Optional<Wallet> walletOpt = walletRepository.findByUserId(bidder.getId());
        BigDecimal availableBalance = walletOpt.map(Wallet::getCoinBalance).orElse(BigDecimal.ZERO);
        BigDecimal heldBidAmount = winningBidHold(walletOpt.orElse(null), ctx);

        String shippingAddress = null;
        if (ctx.order.getAddressId() != null) {
            shippingAddress = addressRepository.findById(ctx.order.getAddressId()).map(Address::getAddressText).orElse(null);
        }
        if (shippingAddress == null) {
            List<Address> addresses = addressRepository.findByUserIdOrderByIsDefaultDescIdDesc(bidder.getId());
            if (!addresses.isEmpty()) {
                shippingAddress = addresses.get(0).getAddressText();
            }
        }

        List<Map<String, Object>> availableMethods = new ArrayList<>();
        availableMethods.add(Map.of("code", "WALLET", "name", "Ví nội bộ AuctionHub", "enabled", true));
        for (PaymentGateway gw : gateways.values()) {
            availableMethods.add(Map.of("code", gw.code(), "name", gw.displayName(), "enabled", gw.isEnabled()));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", ctx.order.getId());
        data.put("orderStatus", ctx.order.getOrderStatus());
        data.put("auctionId", ctx.auction.getId());
        data.put("productTitle", ctx.productTitle);
        data.put("imageUrl", ctx.imageUrl);
        data.put("sellerName", ctx.sellerName);
        data.put("winningPrice", ctx.winningPrice);
        data.put("lockedDeposit", ctx.lockedDeposit);
        data.put("payableAmount", ctx.payableAmount);
        data.put("availableBalance", availableBalance);
        // Tiền đang giữ cho chính giá trúng này được dùng để trả đơn, nên phải tính vào khả năng thanh toán.
        data.put("heldBidAmount", heldBidAmount);
        data.put("spendableBalance", availableBalance.add(heldBidAmount));
        data.put("shippingAddress", shippingAddress);
        data.put("paymentMethods", availableMethods);
        data.put("createdAt", ctx.order.getCreatedAt());
        return data;
    }

    public Map<String, Object> requestPaymentOtp(Long orderId, PayWinningAuctionRequestDTO req) {
        User bidder = getCurrentUser();
        OrderContext ctx = loadAndVerifyWinnerOrder(orderId, bidder.getId());
        validateOrderPayable(orderId, ctx);

        String method =
            req == null || StringUtils.isBlank(req.getPaymentMethod()) ? "WALLET" : req.getPaymentMethod().trim().toUpperCase(Locale.ROOT);
        if ("WALLET".equals(method)) {
            Wallet wallet = walletRepository
                .findByUserId(bidder.getId())
                .orElseThrow(() -> new BadRequestServiceException("Ví người dùng chưa được khởi tạo", ENTITY_NAME, "walletnotfound"));
            if (wallet.getCoinBalance().add(winningBidHold(wallet, ctx)).compareTo(ctx.payableAmount) < 0) {
                throw new BadRequestServiceException("Số dư ví không đủ để thanh toán đơn hàng", ENTITY_NAME, "insufficientbalance");
            }
        }

        String email = bidder.getEmail();
        if (StringUtils.isBlank(email)) {
            throw new BadRequestServiceException("Tài khoản chưa có email để nhận mã OTP", ENTITY_NAME, "emailmissing");
        }

        otpAttemptGuard.checkSendAllowed(email, OTP_TYPE_PREFIX + orderId);
        String otpCode = String.valueOf(100000 + RANDOM.nextInt(900000));
        OtpVerification otp = new OtpVerification();
        otp.setEmail(email);
        otp.setOtpCode(otpCode);
        otp.setOtpType(OTP_TYPE_PREFIX + orderId);
        otp.setExpiresAt(Instant.now().plusSeconds(300));
        otp.setUsed(false);
        otp.setCreatedAt(Instant.now());
        otpVerificationRepository.save(otp);

        // Chỉ ghi mã OTP ra log ở profile dev (mức DEBUG) để hỗ trợ kiểm thử; không bao giờ ghi ở môi trường khác.
        if (LOG.isDebugEnabled() && isDevProfile()) {
            LOG.debug("[DEV OTP] Mã xác nhận thanh toán đơn hàng #{} cho {} là: {}", orderId, email, otpCode);
        }
        if (mailUsername != null && !mailUsername.isBlank()) {
            String recipientName = StringUtils.defaultIfBlank(bidder.getFullName(), bidder.getLogin());
            String content =
                "Xin chào " +
                recipientName +
                ",\n\nMã OTP xác nhận thanh toán đơn hàng #ORD-" +
                orderId +
                " (số tiền " +
                ctx.payableAmount +
                " VND) của bạn là: " +
                otpCode +
                "\nMã có hiệu lực trong 5 phút.";
            mailService.sendEmail(email, "[AuctionHub] Mã OTP xác nhận thanh toán đơn hàng #ORD-" + orderId, content, false, false);
        } else {
            LOG.warn("SPRING_MAIL_USERNAME chưa được cấu hình, bỏ qua gửi email OTP thanh toán tới {}", email);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("sent", true);
        res.put("email", maskEmail(email));
        res.put("expiresInSeconds", 300);
        res.put("orderId", orderId);
        res.put("payableAmount", ctx.payableAmount);
        return res;
    }

    public Map<String, Object> payWinningAuction(Long orderId, PayWinningAuctionRequestDTO req) {
        User bidder = getCurrentUser();
        // Khóa dòng đơn hàng (SELECT … FOR UPDATE) trước mọi kiểm tra: hai yêu cầu thanh toán đồng thời cho cùng đơn
        // sẽ chạy tuần tự, yêu cầu sau thấy trạng thái đã thanh toán và bị từ chối.
        AuctionOrder lockedOrder = orderRepository
            .findByIdForUpdate(orderId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng"));
        OrderContext ctx = loadAndVerifyWinnerOrder(lockedOrder, bidder.getId());
        validateOrderPayable(orderId, ctx);

        if (req != null && req.getAmount() != null && req.getAmount().compareTo(ctx.payableAmount) != 0) {
            throw new BadRequestServiceException(
                "Số tiền thanh toán không khớp với số tiền cần thanh toán (" + ctx.payableAmount + ")",
                ENTITY_NAME,
                "invalidamount"
            );
        }

        String method =
            req == null || StringUtils.isBlank(req.getPaymentMethod()) ? "WALLET" : req.getPaymentMethod().trim().toUpperCase(Locale.ROOT);

        if ("SEPAY".equals(method)) {
            PaymentGateway sepay = gateways.get("SEPAY");
            if (sepay == null || !sepay.isEnabled()) {
                throw new BadRequestServiceException(
                    "Cổng thanh toán SePay chưa được kích hoạt, vui lòng chọn Ví nội bộ hoặc Sandbox",
                    ENTITY_NAME,
                    "gatewaydisabled"
                );
            }
            Payment pendingPayment = new Payment();
            pendingPayment.setOrderId(orderId);
            pendingPayment.setAmount(ctx.payableAmount);
            pendingPayment.setPaymentStatus(STATUS_UNPAID);
            pendingPayment.setCreatedAt(Instant.now());
            pendingPayment = paymentRepository.save(pendingPayment);

            Map<String, Object> res = new LinkedHashMap<>();
            res.put("paymentId", pendingPayment.getId());
            res.put("status", pendingPayment.getPaymentStatus());
            res.put("orderId", orderId);
            res.put("orderStatus", ctx.order.getOrderStatus());
            res.put("paymentMethod", method);
            res.put("paidAmount", ctx.payableAmount);
            return res;
        }

        if (!"WALLET".equals(method) && !"SANDBOX".equals(method)) {
            throw new BadRequestServiceException("Phương thức thanh toán không hợp lệ", ENTITY_NAME, "invalidpaymentmethod");
        }
        if ("SANDBOX".equals(method)) {
            // SANDBOX không trừ tiền thật: chỉ cho phép khi cổng giả lập được bật (môi trường dev).
            PaymentGateway sandbox = gateways.get("SANDBOX");
            if (sandbox == null || !sandbox.isEnabled()) {
                throw new BadRequestServiceException(
                    "Cổng thanh toán Sandbox chưa được kích hoạt, vui lòng thanh toán bằng Ví nội bộ",
                    ENTITY_NAME,
                    "gatewaydisabled"
                );
            }
        }

        // Địa chỉ giao hàng phải thuộc về chính người thắng (chống IDOR), kiểm tra trước khi trừ tiền.
        Long shippingAddressId = null;
        if (req != null && req.getAddressId() != null) {
            shippingAddressId = addressRepository
                .findById(req.getAddressId())
                .filter(a -> bidder.getId().equals(a.getUserId()))
                .map(Address::getId)
                .orElseThrow(() -> new BadRequestServiceException("Địa chỉ giao hàng không hợp lệ", ENTITY_NAME, "addressinvalid"));
        }

        verifyPaymentOtp(bidder, orderId, req != null ? req.getOtpCode() : null);

        Instant now = Instant.now();
        Wallet wallet = null;
        if ("WALLET".equals(method)) {
            wallet = walletRepository
                .findByUserIdForUpdate(bidder.getId())
                .orElseThrow(() -> new BadRequestServiceException("Ví người dùng chưa được khởi tạo", ENTITY_NAME, "walletnotfound"));

            // Ví đã bị trừ đủ giá trúng lúc đặt giá (BID_HOLD): trả khoản giữ về trước rồi mới thu tiền đơn hàng,
            // nếu không người thắng bị trừ tiền hai lần.
            releaseWinningBidHold(wallet, ctx, now);
            if (wallet.getCoinBalance().compareTo(ctx.payableAmount) < 0) {
                throw new BadRequestServiceException("Số dư ví không đủ để thanh toán đơn hàng", ENTITY_NAME, "insufficientbalance");
            }
            wallet.setCoinBalance(wallet.getCoinBalance().subtract(ctx.payableAmount));
            walletRepository.save(wallet);
        } else {
            // Đơn được trả qua cổng ngoài: tiền giữ giá không còn dùng tới, trả lại ví để không bị treo.
            walletRepository.findByUserIdForUpdate(bidder.getId()).ifPresent(holdWallet -> {
                releaseWinningBidHold(holdWallet, ctx, now);
                walletRepository.save(holdWallet);
            });
        }

        Payment payment = new Payment();
        payment.setOrderId(orderId);
        payment.setAmount(ctx.payableAmount);
        payment.setPaymentStatus(STATUS_PAID);
        payment.setCreatedAt(now);
        payment = paymentRepository.save(payment);

        if (wallet != null && ctx.payableAmount.compareTo(BigDecimal.ZERO) > 0) {
            WalletTransaction tx = new WalletTransaction();
            tx.setWalletId(wallet.getId());
            tx.setPaymentId(payment.getId());
            tx.setTransactionType("ORDER_PAYMENT");
            tx.setAmount(ctx.payableAmount);
            tx.setStatus("SUCCESS");
            tx.setGateway("WALLET");
            tx.setDescription("Thanh toán đơn hàng trúng đấu giá #" + orderId);
            tx.setCreatedAt(now);
            walletTransactionRepository.save(tx);
        }

        if (ctx.lockedDepositEntity != null) {
            ctx.lockedDepositEntity.setStatus("APPLIED");
            depositRepository.save(ctx.lockedDepositEntity);
        }

        if (shippingAddressId != null) {
            ctx.order.setAddressId(shippingAddressId);
        }
        ctx.order.setOrderStatus(ORDER_AWAITTING_DELIVERY);
        orderRepository.save(ctx.order);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", payment.getId());
        data.put("status", payment.getPaymentStatus());
        data.put("orderId", orderId);
        data.put("orderStatus", ctx.order.getOrderStatus());
        data.put("paymentMethod", method);
        data.put("paidAmount", ctx.payableAmount);
        data.put("winningPrice", ctx.winningPrice);
        data.put("depositApplied", ctx.lockedDeposit);
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getPaymentResult(Long orderId) {
        User bidder = getCurrentUser();
        OrderContext ctx = loadAndVerifyWinnerOrder(orderId, bidder.getId());
        List<Payment> payments = paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(orderId);
        Payment latest = payments.isEmpty() ? null : payments.get(0);
        String paymentStatus = latest != null ? normalizePaymentStatus(latest.getPaymentStatus()) : STATUS_UNPAID;
        String orderStatus = normalizeOrderStatus(ctx.order.getOrderStatus(), paymentStatus);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", ctx.order.getId());
        data.put("orderStatus", orderStatus);
        data.put("auctionId", ctx.auction.getId());
        data.put("productTitle", ctx.productTitle);
        data.put("imageUrl", ctx.imageUrl);
        data.put("paymentId", latest != null ? latest.getId() : null);
        data.put("paymentStatus", paymentStatus);
        data.put("paidAmount", latest != null ? latest.getAmount() : ctx.payableAmount);
        data.put("winningPrice", ctx.winningPrice);
        data.put("depositApplied", ctx.lockedDeposit);
        data.put("createdAt", latest != null ? latest.getCreatedAt() : ctx.order.getCreatedAt());
        return data;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getMyOrders(String status, String q) {
        User bidder = getCurrentUser();
        List<AuctionOrder> orders = orderRepository.findByWinnerBidderId(bidder.getId());
        String normalizedFilter = StringUtils.trimToNull(status);
        String query = StringUtils.trimToNull(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AuctionOrder order : orders) {
            OrderContext ctx = loadAndVerifyWinnerOrder(order.getId(), bidder.getId());
            Map<String, Object> item = buildBidderOrderSummary(ctx, bidder);
            String orderStatus = Objects.toString(item.get("orderStatus"), "");
            if (normalizedFilter != null && !normalizedFilter.equalsIgnoreCase(orderStatus)) {
                continue;
            }
            if (query != null) {
                String lower = query.toLowerCase(Locale.ROOT);
                String orderCode = ("#ORD-" + order.getId()).toLowerCase(Locale.ROOT);
                String auctionCode = ("#AUC-" + ctx.auction.getId()).toLowerCase(Locale.ROOT);
                String title = Objects.toString(ctx.productTitle, "").toLowerCase(Locale.ROOT);
                if (!orderCode.contains(lower) && !auctionCode.contains(lower) && !title.contains(lower)) {
                    continue;
                }
            }
            items.add(item);
        }
        return items;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getMyOrderDetail(Long orderId) {
        User bidder = getCurrentUser();
        OrderContext ctx = loadAndVerifyWinnerOrder(orderId, bidder.getId());
        Map<String, Object> detail = buildBidderOrderSummary(ctx, bidder);

        List<Payment> payments = paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(orderId);
        Payment latestPayment = payments.isEmpty() ? null : payments.get(0);
        Optional<Shipment> shipmentOpt = shipmentRepository.findTopByOrderIdOrderByUpdatedAtDescIdDesc(orderId);

        List<Map<String, Object>> timeline = new ArrayList<>();
        timeline.add(
            Map.of(
                "title",
                "Lập biên bản đấu giá thành công & Chốt lệnh trúng giá",
                "description",
                "Ghi nhận mức giá trúng đấu giá " + ctx.winningPrice + " ₫ cho phiên #AUC-" + ctx.auction.getId(),
                "timestamp",
                ctx.order.getCreatedAt()
            )
        );
        if (ctx.lockedDeposit.compareTo(BigDecimal.ZERO) > 0) {
            timeline.add(
                Map.of(
                    "title",
                    "Khấu trừ tiền đặt cọc đã ký quỹ",
                    "description",
                    "Khoản đặt cọc " + ctx.lockedDeposit + " ₫ được áp dụng vào nghĩa vụ thanh toán.",
                    "timestamp",
                    ctx.order.getCreatedAt()
                )
            );
        }
        if (latestPayment != null && STATUS_PAID.equalsIgnoreCase(normalizePaymentStatus(latestPayment.getPaymentStatus()))) {
            timeline.add(
                Map.of(
                    "title",
                    "Hoàn tất thanh toán phần còn lại",
                    "description",
                    "Đã thanh toán " + latestPayment.getAmount() + " ₫ (#PAY-" + latestPayment.getId() + ").",
                    "timestamp",
                    latestPayment.getCreatedAt()
                )
            );
        }
        shipmentOpt.ifPresent(s ->
            timeline.add(
                Map.of(
                    "title",
                    "Cập nhật vận chuyển (" + StringUtils.defaultIfBlank(s.getDeliveryStatus(), "AWAITTING DELIVERY") + ")",
                    "description",
                    "Trạng thái giao vận: " + StringUtils.defaultIfBlank(s.getDeliveryStatus(), "PREPARING"),
                    "timestamp",
                    s.getUpdatedAt() != null ? s.getUpdatedAt() : ctx.order.getCreatedAt()
                )
            )
        );
        detail.put("timeline", timeline);
        return detail;
    }

    private Map<String, Object> buildBidderOrderSummary(OrderContext ctx, User bidder) {
        List<Payment> payments = paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(ctx.order.getId());
        Payment latestPayment = payments.isEmpty() ? null : payments.get(0);
        String paymentStatus = latestPayment != null ? normalizePaymentStatus(latestPayment.getPaymentStatus()) : STATUS_UNPAID;
        String orderStatus = normalizeOrderStatus(ctx.order.getOrderStatus(), paymentStatus);

        Optional<Shipment> shipmentOpt = shipmentRepository.findTopByOrderIdOrderByUpdatedAtDescIdDesc(ctx.order.getId());
        String shippingAddress = resolveShippingAddress(ctx.order, bidder.getId());

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("orderId", ctx.order.getId());
        item.put("auctionId", ctx.auction.getId());
        item.put("orderStatus", orderStatus);
        item.put("paymentStatus", paymentStatus);
        item.put("productTitle", ctx.productTitle);
        item.put("imageUrl", ctx.imageUrl);
        item.put("sellerName", ctx.sellerName);
        item.put("startingPrice", ctx.auction.getStartingPrice());
        item.put("winningPrice", ctx.winningPrice);
        item.put("lockedDeposit", ctx.lockedDeposit);
        item.put("payableAmount", ctx.payableAmount);
        item.put("paidAmount", STATUS_PAID.equals(paymentStatus) && latestPayment != null ? latestPayment.getAmount() : BigDecimal.ZERO);
        item.put("paymentId", latestPayment != null ? latestPayment.getId() : null);
        item.put("shippingAddress", shippingAddress);
        item.put("recipientName", StringUtils.defaultIfBlank(bidder.getFullName(), bidder.getLogin()));
        item.put("recipientPhone", bidder.getPhone());
        item.put("trackingCode", null);
        item.put("carrierName", null);
        item.put("shipmentStatus", shipmentOpt.map(Shipment::getDeliveryStatus).orElse(null));
        item.put("createdAt", ctx.order.getCreatedAt());
        return item;
    }

    private String resolveShippingAddress(AuctionOrder order, Long bidderId) {
        if (order.getAddressId() != null) {
            String addr = addressRepository.findById(order.getAddressId()).map(Address::getAddressText).orElse(null);
            if (addr != null) {
                return addr;
            }
        }
        List<Address> addresses = addressRepository.findByUserIdOrderByIsDefaultDescIdDesc(bidderId);
        return addresses.isEmpty() ? null : addresses.get(0).getAddressText();
    }

    /**
     * Tiền đang giữ trong ví cho giá trúng của đơn này. Bằng 0 nếu lượt đặt giá không đi qua BID_HOLD (dữ liệu cũ/seed)
     * hoặc khoản giữ đã được hoàn. Giao dịch BID_REFUND không gắn phiên nên chặn thêm theo tổng đang giữ của cả ví.
     */
    private BigDecimal winningBidHold(Wallet wallet, OrderContext ctx) {
        if (wallet == null || ctx.winnerDepositId == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal heldForAuction = walletTransactionRepository
            .findByDepositIdInOrderByCreatedAtAscIdAsc(List.of(ctx.winnerDepositId))
            .stream()
            .filter(t -> WalletService.TYPE_BID_HOLD.equals(t.getTransactionType()) && WalletService.STATUS_SUCCESS.equals(t.getStatus()))
            .map(WalletTransaction::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (heldForAuction.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal heldInWallet = WalletService.nz(
            walletTransactionRepository.sumSuccessAmountByWalletIdAndType(wallet.getId(), WalletService.TYPE_BID_HOLD)
        ).subtract(
            WalletService.nz(walletTransactionRepository.sumSuccessAmountByWalletIdAndType(wallet.getId(), WalletService.TYPE_BID_REFUND))
        );
        return ctx.winningPrice.min(heldForAuction).min(heldInWallet).max(BigDecimal.ZERO);
    }

    /** Hoàn khoản giữ giá trúng về ví (ghi BID_REFUND). Gọi khi đã khóa dòng ví; người gọi lưu ví. */
    private void releaseWinningBidHold(Wallet wallet, OrderContext ctx, Instant now) {
        BigDecimal held = winningBidHold(wallet, ctx);
        if (held.signum() <= 0) {
            return;
        }
        wallet.setCoinBalance(wallet.getCoinBalance().add(held));
        WalletTransaction tx = new WalletTransaction();
        tx.setWalletId(wallet.getId());
        tx.setDepositId(ctx.winnerDepositId);
        tx.setTransactionType(WalletService.TYPE_BID_REFUND);
        tx.setAmount(held);
        tx.setStatus(WalletService.STATUS_SUCCESS);
        tx.setDescription("Tất toán tiền giữ giá của đơn hàng trúng đấu giá #" + ctx.order.getId());
        tx.setCreatedAt(now);
        walletTransactionRepository.save(tx);
    }

    private void validateOrderPayable(Long orderId, OrderContext ctx) {
        boolean alreadyPaid = paymentRepository
            .findByOrderIdOrderByCreatedAtDescIdDesc(orderId)
            .stream()
            .anyMatch(p -> STATUS_PAID.equalsIgnoreCase(normalizePaymentStatus(p.getPaymentStatus())));
        boolean canPayOrder =
            ORDER_PENDING_PAYMENT.equalsIgnoreCase(ctx.order.getOrderStatus()) ||
            STATUS_UNPAID.equalsIgnoreCase(ctx.order.getOrderStatus());
        if (alreadyPaid || !canPayOrder) {
            throw new BadRequestServiceException(
                "Đơn hàng đã được thanh toán hoặc không ở trạng thái chờ thanh toán",
                ENTITY_NAME,
                "alreadycompleted"
            );
        }
    }

    private void verifyPaymentOtp(User bidder, Long orderId, String otpCode) {
        if (StringUtils.isBlank(otpCode)) {
            throw new BadRequestServiceException("Vui lòng nhập mã OTP xác nhận thanh toán", ENTITY_NAME, "otprequired");
        }
        OtpVerification otp = otpVerificationRepository
            .findTopByEmailIgnoreCaseAndOtpTypeAndUsedFalseOrderByCreatedAtDesc(bidder.getEmail(), OTP_TYPE_PREFIX + orderId)
            .orElseThrow(() -> new BadRequestServiceException("Mã OTP không tồn tại hoặc đã hết hạn", ENTITY_NAME, "otpinvalid"));

        otpAttemptGuard.assertNotLocked(otp.getId());
        if (otp.getExpiresAt().isBefore(Instant.now())) {
            throw new BadRequestServiceException("Mã OTP không đúng hoặc đã hết hạn", ENTITY_NAME, "otpinvalid");
        }
        if (!otp.getOtpCode().equals(otpCode.trim())) {
            throw otpAttemptGuard.recordFailure(otp.getId());
        }
        // Tiêu thụ OTP nguyên tử: chỉ một yêu cầu cập nhật được used=false → true, yêu cầu đồng thời còn lại bị từ chối.
        if (otpVerificationRepository.markUsedIfUnused(otp.getId()) != 1) {
            throw new BadRequestServiceException("Mã OTP không tồn tại hoặc đã được sử dụng", ENTITY_NAME, "otpinvalid");
        }
        otp.setUsed(true);
    }

    private boolean isDevProfile() {
        return environment != null && environment.acceptsProfiles(Profiles.of(JHipsterConstants.SPRING_PROFILE_DEVELOPMENT));
    }

    private String normalizePaymentStatus(String raw) {
        if (StringUtils.isBlank(raw)) {
            return STATUS_UNPAID;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("PAID".equals(upper) || "COMPLETED".equals(upper) || "SUCCESS".equals(upper)) {
            return STATUS_PAID;
        }
        return STATUS_UNPAID;
    }

    private String normalizeOrderStatus(String raw, String paymentStatus) {
        if (StringUtils.isBlank(raw)) {
            return STATUS_PAID.equals(paymentStatus) ? ORDER_AWAITTING_DELIVERY : STATUS_UNPAID;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "PENDING_PAYMENT", "UNPAID" -> STATUS_PAID.equals(paymentStatus) ? ORDER_AWAITTING_DELIVERY : STATUS_UNPAID;
            case "PAID", "PROCESSING", "WAITING_DELIVERY", "AWAITTING_DELIVERY", "AWAITTING DELIVERY" -> ORDER_AWAITTING_DELIVERY;
            case "SHIPPING", "SHIPPED", "DELIVERY" -> "DELIVERY";
            case "DELIVERED", "COMPLETED" -> "COMPLETED";
            case "REFUND", "REFUNDED", "CANCELLED" -> "REFUND";
            default -> upper;
        };
    }

    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 2) {
            return email;
        }
        return email.substring(0, 2) + "***" + email.substring(at);
    }

    private OrderContext loadAndVerifyWinnerOrder(Long orderId, Long bidderId) {
        AuctionOrder order = orderRepository.findById(orderId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng"));
        return loadAndVerifyWinnerOrder(order, bidderId);
    }

    private OrderContext loadAndVerifyWinnerOrder(AuctionOrder order, Long bidderId) {
        Auction auction = auctionRepository
            .findById(order.getAuctionId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));

        AuctionResult result = auctionResultRepository
            .findById(auction.getId())
            .orElseThrow(() -> new BadRequestServiceException("Phiên đấu giá chưa có kết quả thắng", ENTITY_NAME, "resultnotfound"));

        Bid winningBid = result.getWinningBidId() != null ? bidRepository.findById(result.getWinningBidId()).orElse(null) : null;
        if (winningBid == null || !bidderId.equals(winningBid.getBidderId())) {
            throw new AccessDeniedException("Bạn không phải người thắng đấu giá của đơn hàng này");
        }

        BigDecimal winningPrice = winningBid.getBidAmount();
        Optional<Deposit> winnerDeposit = depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(auction.getId(), bidderId);
        Optional<Deposit> depositOpt = winnerDeposit.filter(
            d -> "LOCKED".equalsIgnoreCase(d.getStatus()) || "APPLIED".equalsIgnoreCase(d.getStatus())
        );
        BigDecimal lockedDeposit = depositOpt.map(Deposit::getAmount).orElse(BigDecimal.ZERO);
        Deposit lockedEntity = depositOpt.filter(d -> "LOCKED".equalsIgnoreCase(d.getStatus())).orElse(null);
        BigDecimal payableAmount = winningPrice.subtract(lockedDeposit).max(BigDecimal.ZERO);

        Product product = productRepository.findById(auction.getProductId()).orElse(null);
        String productTitle = product != null ? ProductInfoFormat.parse(product.getProductInformation()).name() : null;
        String imageUrl =
            product != null
                ? productImageRepository
                      .findByProductIdOrderByIdAsc(product.getId())
                      .stream()
                      .findFirst()
                      .map(ProductImage::getImageUrl)
                      .orElse(null)
                : null;
        String sellerName =
            product != null
                ? userRepository
                      .findById(product.getSellerId())
                      .map(u -> StringUtils.defaultIfBlank(u.getFullName(), u.getLogin()))
                      .orElse(null)
                : null;

        return new OrderContext(
            order,
            auction,
            productTitle,
            imageUrl,
            sellerName,
            winningPrice,
            lockedDeposit,
            payableAmount,
            lockedEntity,
            winnerDeposit.map(Deposit::getId).orElse(null)
        );
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
    }

    private record OrderContext(
        AuctionOrder order,
        Auction auction,
        String productTitle,
        String imageUrl,
        String sellerName,
        BigDecimal winningPrice,
        BigDecimal lockedDeposit,
        BigDecimal payableAmount,
        Deposit lockedDepositEntity,
        Long winnerDepositId
    ) {}
}
