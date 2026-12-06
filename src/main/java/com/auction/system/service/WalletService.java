package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PageResponseDTO;
import com.auction.system.service.dto.SepayWebhookDTO;
import com.auction.system.service.payment.PaymentGateway;
import com.auction.system.service.payment.SandboxPaymentGateway;
import com.auction.system.service.payment.SepayPaymentGateway;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Module Ví (WAL-01..06): tổng quan, nạp tiền qua cổng thanh toán, rút tiền, lịch sử và chi tiết giao dịch.
 * <p>
 * Quy ước số dư: {@code wallet.coin_balance} là số dư khả dụng. Khóa cọc và yêu cầu rút trừ ngay vào số dư khả dụng;
 * hoàn cọc / hủy / từ chối rút cộng trả lại. Tổng tài sản = khả dụng + đang khóa cọc + chờ rút. 1 coin = 1 VNĐ.
 */
@Service
@Transactional(readOnly = true)
public class WalletService {

    static final String ENTITY_NAME = "wallet";

    // Loại giao dịch
    public static final String TYPE_TOPUP = "TOPUP";
    public static final String TYPE_WITHDRAWAL = "WITHDRAWAL";
    public static final String TYPE_DEPOSIT_LOCK = "DEPOSIT_LOCK";
    public static final String TYPE_DEPOSIT_RELEASE = "DEPOSIT_RELEASE";
    public static final String TYPE_DEPOSIT_DEDUCT = "DEPOSIT_DEDUCT";
    public static final String TYPE_ORDER_PAYMENT = "ORDER_PAYMENT";
    public static final String TYPE_REFUND = "REFUND";
    /** Các loại giao dịch do module Bidding (dev) ghi: hoàn cọc khi hủy đăng ký, giữ/hoàn tiền đặt giá. */
    public static final String TYPE_DEPOSIT_REFUND = "DEPOSIT_REFUND";
    public static final String TYPE_BID_HOLD = "BID_HOLD";
    public static final String TYPE_BID_REFUND = "BID_REFUND";

    // Trạng thái giao dịch
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    // Trạng thái yêu cầu rút
    public static final String WITHDRAWAL_PENDING = "PENDING";
    public static final String WITHDRAWAL_CANCELLED = "CANCELLED";

    static final String DEPOSIT_LOCKED = "LOCKED";
    static final List<String> DEPOSIT_LOCKED_ONLY = List.of(DEPOSIT_LOCKED);

    public static final BigDecimal MIN_TOPUP = BigDecimal.valueOf(10_000);
    public static final BigDecimal MAX_TOPUP = BigDecimal.valueOf(500_000_000);
    public static final BigDecimal MIN_WITHDRAWAL = BigDecimal.valueOf(50_000);
    public static final int MAX_PENDING_WITHDRAWALS = 3;

    private static final Set<String> CREDIT_TYPES = Set.of(
        TYPE_TOPUP,
        TYPE_DEPOSIT_RELEASE,
        TYPE_DEPOSIT_REFUND,
        TYPE_BID_REFUND,
        TYPE_REFUND
    );
    private static final Map<String, List<String>> TYPE_GROUPS = Map.of(
        "TOPUP",
        List.of(TYPE_TOPUP),
        "WITHDRAWAL",
        List.of(TYPE_WITHDRAWAL),
        "DEPOSIT",
        List.of(TYPE_DEPOSIT_LOCK, TYPE_DEPOSIT_RELEASE, TYPE_DEPOSIT_REFUND, TYPE_DEPOSIT_DEDUCT),
        "BID",
        List.of(TYPE_BID_HOLD, TYPE_BID_REFUND),
        "PAYMENT",
        List.of(TYPE_ORDER_PAYMENT),
        "REFUND",
        List.of(TYPE_REFUND)
    );
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Logger LOG = LoggerFactory.getLogger(WalletService.class);

    /**
     * Mã nạp tiền = tiền tố + 8 ký tự chữ/số, khớp "Cấu trúc mã thanh toán" trên SePay (tiền tố NAP, hậu tố 6–8 ký tự
     * số và chữ). Không có dấu gạch vì ngân hàng thường bỏ ký tự đặc biệt khỏi nội dung chuyển khoản.
     */
    public static final String TOPUP_CODE_PREFIX = "NAP";
    private static final int TOPUP_CODE_SUFFIX_LENGTH = 8;
    private static final char[] TOPUP_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final Pattern TOPUP_CODE_IN_CONTENT = Pattern.compile(
        "(?i)" + TOPUP_CODE_PREFIX + "[A-Z0-9]{" + TOPUP_CODE_SUFFIX_LENGTH + "}"
    );
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final WithdrawalRequestRepository withdrawalRepository;
    private final DepositRepository depositRepository;
    private final AuctionRepository auctionRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final Map<String, PaymentGateway> gateways;

    @PersistenceContext
    private EntityManager entityManager;

    public WalletService(
        WalletRepository walletRepository,
        WalletTransactionRepository transactionRepository,
        WithdrawalRequestRepository withdrawalRepository,
        DepositRepository depositRepository,
        AuctionRepository auctionRepository,
        PaymentRepository paymentRepository,
        UserRepository userRepository,
        NotificationService notificationService,
        List<PaymentGateway> gateways
    ) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.withdrawalRepository = withdrawalRepository;
        this.depositRepository = depositRepository;
        this.auctionRepository = auctionRepository;
        this.paymentRepository = paymentRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.gateways = gateways.stream().collect(Collectors.toMap(g -> g.code(), Function.identity(), (a, b) -> a, LinkedHashMap::new));
    }

    // ------------------------------------------------------------------ WAL-01 Tổng quan

    @Transactional
    public Map<String, Object> getOverview() {
        User user = getCurrentUser();
        Wallet wallet = getOrCreateWallet(user.getId());
        Map<String, Object> data = balances(wallet, user.getId());
        data.put(
            "recentTransactions",
            toTransactionItems(transactionRepository.findTop5ByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId()))
        );
        data.put(
            "lockedDeposits",
            depositRepository
                .findTop5ByBidderIdAndStatusOrderByIdDesc(user.getId(), DEPOSIT_LOCKED)
                .stream()
                .map(this::depositBrief)
                .toList()
        );
        data.put("lockedDepositCount", depositRepository.countByBidderIdAndStatusIn(user.getId(), DEPOSIT_LOCKED_ONLY));
        data.put(
            "gateways",
            gateways
                .values()
                .stream()
                .map(g -> Map.<String, Object>of("code", g.code(), "name", g.displayName(), "enabled", g.isEnabled()))
                .toList()
        );
        data.put("limits", limits());
        return data;
    }

    Map<String, Object> balances(Wallet wallet, Long userId) {
        BigDecimal available = nz(wallet.getCoinBalance());
        BigDecimal locked = nz(depositRepository.sumAmountByBidderIdAndStatusIn(userId, DEPOSIT_LOCKED_ONLY));
        BigDecimal pending = nz(withdrawalRepository.sumAmountByWalletIdAndStatus(wallet.getId(), WITHDRAWAL_PENDING));
        // Tiền đang giữ cho giá đặt cao nhất (module Bidding trừ BID_HOLD, hoàn BID_REFUND khi bị vượt giá).
        BigDecimal bidHold = nz(transactionRepository.sumSuccessAmountByWalletIdAndType(wallet.getId(), TYPE_BID_HOLD))
            .subtract(nz(transactionRepository.sumSuccessAmountByWalletIdAndType(wallet.getId(), TYPE_BID_REFUND)))
            .max(BigDecimal.ZERO);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("walletId", wallet.getId());
        data.put("currency", "VND");
        data.put("coinRate", 1);
        data.put("availableBalance", available);
        data.put("lockedBalance", locked);
        data.put("pendingWithdrawal", pending);
        data.put("bidHoldBalance", bidHold);
        data.put("totalBalance", available.add(locked).add(pending).add(bidHold));
        return data;
    }

    private Map<String, Object> limits() {
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("minTopup", MIN_TOPUP);
        limits.put("maxTopup", MAX_TOPUP);
        limits.put("minWithdrawal", MIN_WITHDRAWAL);
        limits.put("maxPendingWithdrawals", MAX_PENDING_WITHDRAWALS);
        return limits;
    }

    // ------------------------------------------------------------------ WAL-02 / WAL-03 Nạp tiền

    @Transactional
    public Map<String, Object> createTopup(BigDecimal amount, String gatewayCode) {
        User user = getCurrentUser();
        BigDecimal value = requireWholeAmount(amount);
        if (value.compareTo(MIN_TOPUP) < 0 || value.compareTo(MAX_TOPUP) > 0) {
            throw bad("Số tiền nạp phải từ 10.000 ₫ đến 500.000.000 ₫", "topupamountinvalid");
        }
        String code = StringUtils.defaultIfBlank(gatewayCode, SandboxPaymentGateway.CODE).trim().toUpperCase(Locale.ROOT);
        PaymentGateway gateway = gateways.get(code);
        if (gateway == null || !gateway.isEnabled()) {
            throw bad("Cổng thanh toán chưa được hỗ trợ", "gatewayunsupported");
        }
        Wallet wallet = getOrCreateWallet(user.getId());

        WalletTransaction tx = new WalletTransaction();
        tx.setWalletId(wallet.getId());
        tx.setTransactionType(TYPE_TOPUP);
        tx.setAmount(value);
        tx.setStatus(STATUS_PENDING);
        tx.setGateway(gateway.code());
        tx.setReferenceCode(newTopupCode());
        tx.setDescription("Nạp tiền vào ví qua " + gateway.displayName());
        tx = transactionRepository.save(tx);

        Map<String, Object> data = topupView(tx, wallet, user.getId());
        data.put("paymentUrl", gateway.createPaymentUrl(tx));
        return data;
    }

    @Transactional
    public Map<String, Object> getTopup(String referenceCode) {
        User user = getCurrentUser();
        Wallet wallet = getOrCreateWallet(user.getId());
        WalletTransaction tx = findOwnTopup(referenceCode, wallet);
        return topupView(tx, wallet, user.getId());
    }

    /**
     * Callback của cổng Sandbox. Idempotent: chỉ giao dịch đang PENDING mới được xử lý, gọi lại không cộng tiền trùng.
     */
    @Transactional
    public Map<String, Object> completeSandboxTopup(String referenceCode, String result) {
        User user = getCurrentUser();
        WalletTransaction tx = transactionRepository
            .findByReferenceCodeForUpdate(referenceCode)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch nạp tiền"));
        Wallet wallet = lockExistingWalletByUserId(user.getId()).orElseThrow(() -> new AccessDeniedException("Không có quyền"));
        if (!TYPE_TOPUP.equals(tx.getTransactionType()) || !wallet.getId().equals(tx.getWalletId())) {
            throw new ResourceNotFoundException("Không tìm thấy giao dịch nạp tiền");
        }
        if (!SandboxPaymentGateway.CODE.equals(tx.getGateway())) {
            throw bad("Giao dịch không thuộc cổng Sandbox", "gatewaymismatch");
        }
        PaymentGateway sandbox = gateways.get(SandboxPaymentGateway.CODE);
        if (sandbox == null || !sandbox.isEnabled()) {
            throw bad("Cổng thanh toán Sandbox chưa được kích hoạt", "gatewaydisabled");
        }
        if (STATUS_PENDING.equals(tx.getStatus())) {
            String outcome = StringUtils.defaultString(result).trim().toUpperCase(Locale.ROOT);
            switch (outcome) {
                case "SUCCESS" -> {
                    wallet.setCoinBalance(nz(wallet.getCoinBalance()).add(tx.getAmount()));
                    walletRepository.save(wallet);
                    tx.setStatus(STATUS_SUCCESS);
                    notifyQuietly(user.getId(), "Nạp thành công " + money(tx.getAmount()) + " vào ví (mã " + tx.getReferenceCode() + ").");
                }
                case "FAILED" -> tx.setStatus(STATUS_FAILED);
                case "CANCELLED" -> tx.setStatus(STATUS_CANCELLED);
                default -> throw bad("Kết quả thanh toán không hợp lệ", "resultinvalid");
            }
            tx.setUpdatedAt(Instant.now());
            transactionRepository.save(tx);
        }
        return topupView(tx, wallet, user.getId());
    }

    /**
     * Webhook SePay: cộng tiền cho giao dịch nạp tương ứng với mã thanh toán trong nội dung chuyển khoản.
     * <ul>
     *   <li>Chỉ xử lý tiền vào ({@code transferType = in}); bỏ qua giao dịch không có mã NAP hoặc mã không tồn tại.</li>
     *   <li>Idempotent: khóa giao dịch nạp (PESSIMISTIC_WRITE) và chỉ cộng khi đang PENDING, nên SePay gửi lại cùng
     *   {@code id} nhiều lần cũng không cộng trùng.</li>
     *   <li>Số tiền cộng là số tiền thực nhận ({@code transferAmount}); nếu khác số tiền yêu cầu thì cập nhật lại và ghi chú.</li>
     * </ul>
     * Trả về {@code true} nếu đã cộng tiền ở lần gọi này.
     */
    @Transactional
    public boolean handleSepayWebhook(SepayWebhookDTO payload) {
        if (payload == null || !"in".equalsIgnoreCase(StringUtils.trimToEmpty(payload.transferType()))) {
            return false;
        }
        String code = resolveTopupCode(payload);
        if (code == null) {
            LOG.info("SePay webhook id={} has no top-up code, ignored (content='{}')", payload.id(), payload.content());
            return false;
        }
        BigDecimal received = payload.transferAmount();
        if (received == null || received.signum() <= 0) {
            LOG.warn("SePay webhook id={} for {} has invalid amount {}", payload.id(), code, received);
            return false;
        }
        Optional<WalletTransaction> found = transactionRepository.findByReferenceCodeForUpdate(code);
        if (found.isEmpty() || !TYPE_TOPUP.equals(found.orElseThrow().getTransactionType())) {
            LOG.warn("SePay webhook id={} references unknown top-up code {}", payload.id(), code);
            return false;
        }
        WalletTransaction tx = found.orElseThrow();
        if (!SepayPaymentGateway.CODE.equals(tx.getGateway())) {
            LOG.warn("SePay webhook id={} references top-up {} of gateway {}", payload.id(), code, tx.getGateway());
            return false;
        }
        if (!STATUS_PENDING.equals(tx.getStatus())) {
            // Gửi lại cùng giao dịch, hoặc người dùng chuyển khoản thêm lần nữa với mã đã dùng: cần đối soát thủ công.
            LOG.info("SePay webhook id={} for top-up {} already {}, nothing credited", payload.id(), code, tx.getStatus());
            return false;
        }
        // Khóa ví trực tiếp theo id (không nạp ví trước bằng findById, tránh nhận bản cache cũ trong persistence context).
        Wallet wallet = lockWalletById(tx.getWalletId()).orElse(null);
        Long userId = wallet != null ? wallet.getUserId() : null;
        if (wallet == null) {
            LOG.error("SePay webhook id={}: wallet {} of top-up {} not found", payload.id(), tx.getWalletId(), code);
            return false;
        }
        BigDecimal credited = received.setScale(2, RoundingMode.DOWN);
        StringBuilder note = new StringBuilder("Nạp tiền qua chuyển khoản ")
            .append(StringUtils.defaultIfBlank(payload.gateway(), "ngân hàng"))
            .append(" (SePay #")
            .append(payload.id())
            .append(StringUtils.isBlank(payload.referenceCode()) ? "" : ", mã NH " + payload.referenceCode())
            .append(")");
        if (credited.compareTo(tx.getAmount()) != 0) {
            note.append(" · yêu cầu ").append(money(tx.getAmount())).append(", thực nhận ").append(money(credited));
            tx.setAmount(credited);
        }
        wallet.setCoinBalance(nz(wallet.getCoinBalance()).add(credited));
        walletRepository.save(wallet);
        tx.setStatus(STATUS_SUCCESS);
        tx.setDescription(StringUtils.abbreviate(note.toString(), 255));
        tx.setUpdatedAt(Instant.now());
        transactionRepository.save(tx);
        notifyQuietly(userId, "Nạp thành công " + money(credited) + " vào ví qua chuyển khoản (mã " + code + ").");
        return true;
    }

    /** Dev/test: giả lập SePay báo đã nhận đủ tiền cho lệnh nạp SePay đang chờ của người dùng hiện tại. */
    @Transactional
    public Map<String, Object> simulateSepayTopup(String referenceCode) {
        User user = getCurrentUser();
        Wallet wallet = getOrCreateWallet(user.getId());
        WalletTransaction tx = findOwnTopup(referenceCode, wallet);
        if (!SepayPaymentGateway.CODE.equals(tx.getGateway())) {
            throw bad("Giao dịch không thuộc cổng SePay", "gatewaymismatch");
        }
        if (!STATUS_PENDING.equals(tx.getStatus())) {
            throw bad("Giao dịch không còn chờ thanh toán", "topupnotpending");
        }
        SepayWebhookDTO payload = new SepayWebhookDTO(
            "SIM-" + System.currentTimeMillis(),
            "SePay giả lập",
            LocalDateTime.now(ZONE).toString(),
            null,
            tx.getReferenceCode(),
            tx.getReferenceCode() + " (giao dich gia lap)",
            "in",
            tx.getAmount(),
            "SIMULATED",
            "Giả lập từ môi trường dev"
        );
        handleSepayWebhook(payload);
        WalletTransaction updated = transactionRepository.findByReferenceCode(referenceCode).orElse(tx);
        return topupView(updated, walletRepository.findByUserId(user.getId()).orElse(wallet), user.getId());
    }

    /** Lệnh nạp SePay đang chờ, tạo sau {@code createdAfter} (cho poller SePay API v2). */
    @Transactional(readOnly = true)
    public List<WalletTransaction> findPendingSepayTopups(Instant createdAfter) {
        return transactionRepository.findByTransactionTypeAndGatewayAndStatusAndCreatedAtAfter(
            TYPE_TOPUP,
            SepayPaymentGateway.CODE,
            STATUS_PENDING,
            createdAfter
        );
    }

    /** Mã nạp NAP... của giao dịch SePay: lấy từ {@code code}, nếu không có thì tìm trong nội dung chuyển khoản. */
    public static String resolveTopupCode(SepayWebhookDTO payload) {
        if (StringUtils.isNotBlank(payload.code())) {
            String code = payload.code().trim().toUpperCase(Locale.ROOT);
            if (code.startsWith(TOPUP_CODE_PREFIX)) {
                return code;
            }
        }
        // Dự phòng khi SePay chưa nhận diện được mã: tìm NAPxxxxxxxx trong nội dung chuyển khoản.
        Matcher m = TOPUP_CODE_IN_CONTENT.matcher(StringUtils.defaultString(payload.content()));
        return m.find() ? m.group().toUpperCase(Locale.ROOT) : null;
    }

    private String newTopupCode() {
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder sb = new StringBuilder(TOPUP_CODE_PREFIX);
            for (int i = 0; i < TOPUP_CODE_SUFFIX_LENGTH; i++) {
                sb.append(TOPUP_CODE_ALPHABET[RANDOM.nextInt(TOPUP_CODE_ALPHABET.length)]);
            }
            String code = sb.toString();
            if (transactionRepository.findByReferenceCode(code).isEmpty()) {
                return code;
            }
        }
        throw new IllegalStateException("Không sinh được mã nạp tiền duy nhất");
    }

    private WalletTransaction findOwnTopup(String referenceCode, Wallet wallet) {
        return transactionRepository
            .findByReferenceCode(referenceCode)
            .filter(t -> TYPE_TOPUP.equals(t.getTransactionType()) && wallet.getId().equals(t.getWalletId()))
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch nạp tiền"));
    }

    private Map<String, Object> topupView(WalletTransaction tx, Wallet wallet, Long userId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("transaction", toTransactionItem(tx, Map.of(), Map.of()));
        PaymentGateway gateway = gateways.get(tx.getGateway());
        data.put("gatewayName", gateway != null ? gateway.displayName() : tx.getGateway());
        data.put("paymentInfo", gateway != null && STATUS_PENDING.equals(tx.getStatus()) ? gateway.paymentInstructions(tx) : null);
        data.put("wallet", balances(wallet, userId));
        return data;
    }

    // ------------------------------------------------------------------ WAL-04 Rút tiền

    @Transactional
    public Map<String, Object> requestWithdrawal(BigDecimal amount, String bankName, String accountNumber, String accountHolder) {
        User user = getCurrentUser();
        BigDecimal value = requireWholeAmount(amount);
        if (value.compareTo(MIN_WITHDRAWAL) < 0) {
            throw bad("Số tiền rút tối thiểu là 50.000 ₫", "withdrawalamounttoosmall");
        }
        String bank = StringUtils.trimToEmpty(bankName);
        String number = StringUtils.deleteWhitespace(StringUtils.defaultString(accountNumber));
        String holder = StringUtils.normalizeSpace(StringUtils.defaultString(accountHolder)).toUpperCase(Locale.ROOT);
        if (bank.isEmpty() || bank.length() > 100) {
            throw bad("Vui lòng chọn ngân hàng nhận tiền", "bankrequired");
        }
        if (!number.matches("\\d{6,20}")) {
            throw bad("Số tài khoản ngân hàng không hợp lệ (6–20 chữ số)", "bankaccountinvalid");
        }
        if (!holder.matches("[A-Z ]{3,100}")) {
            throw bad("Tên chủ tài khoản phải viết IN HOA không dấu", "bankholderinvalid");
        }

        Wallet wallet = lockWallet(user.getId());
        long pendingCount = withdrawalRepository
            .findByWalletIdOrderByCreatedAtDescIdDesc(wallet.getId(), PageRequest.of(0, 50))
            .stream()
            .filter(w -> WITHDRAWAL_PENDING.equals(w.getStatus()))
            .count();
        if (pendingCount >= MAX_PENDING_WITHDRAWALS) {
            throw bad("Bạn đang có " + MAX_PENDING_WITHDRAWALS + " yêu cầu rút chờ xử lý, vui lòng chờ hoặc hủy bớt", "toomanypending");
        }
        if (nz(wallet.getCoinBalance()).compareTo(value) < 0) {
            throw bad("Số tiền rút vượt quá số dư khả dụng (tiền đang khóa cọc không thể rút)", "insufficientbalance");
        }
        wallet.setCoinBalance(wallet.getCoinBalance().subtract(value));
        walletRepository.save(wallet);

        WithdrawalRequest request = new WithdrawalRequest();
        request.setWalletId(wallet.getId());
        request.setAmount(value);
        request.setStatus(WITHDRAWAL_PENDING);
        request.setBankName(bank);
        request.setBankAccountNumber(number);
        request.setBankAccountHolder(holder);
        request = withdrawalRepository.save(request);

        WalletTransaction tx = new WalletTransaction();
        tx.setWalletId(wallet.getId());
        tx.setWithdrawalRequestId(request.getId());
        tx.setTransactionType(TYPE_WITHDRAWAL);
        tx.setAmount(value);
        tx.setStatus(STATUS_PENDING);
        tx.setReferenceCode("WD-" + request.getId());
        tx.setDescription("Rút tiền về " + bank + " " + maskAccount(number));
        transactionRepository.save(tx);

        notifyQuietly(
            user.getId(),
            "Đã ghi nhận yêu cầu rút " + money(value) + " (#WD-" + request.getId() + "), số tiền được giữ chờ Tài chính xử lý."
        );
        return withdrawalView(request, true);
    }

    public PageResponseDTO<Map<String, Object>> listWithdrawals(int page, int size) {
        User user = getCurrentUser();
        Wallet wallet = walletRepository.findByUserId(user.getId()).orElse(null);
        int safePage = Math.max(page, 0);
        int safeSize = clampSize(size);
        if (wallet == null) {
            return new PageResponseDTO<>(List.of(), 0, safePage, safeSize);
        }
        Page<WithdrawalRequest> result = withdrawalRepository.findByWalletIdOrderByCreatedAtDescIdDesc(
            wallet.getId(),
            PageRequest.of(safePage, safeSize)
        );
        return new PageResponseDTO<>(
            result
                .getContent()
                .stream()
                .map(w -> withdrawalView(w, false))
                .toList(),
            result.getTotalElements(),
            safePage,
            safeSize
        );
    }

    public Map<String, Object> getWithdrawal(Long withdrawalId) {
        User user = getCurrentUser();
        return withdrawalView(findOwnWithdrawal(withdrawalId, user.getId()), true);
    }

    @Transactional
    public Map<String, Object> cancelWithdrawal(Long withdrawalId) {
        User user = getCurrentUser();
        // Thứ tự khóa thống nhất với FinanceAdminService.processWithdrawalRequest: yêu cầu rút trước, ví sau (tránh deadlock).
        // Trạng thái PENDING được kiểm tra lại sau khi đã khóa, nên hủy và duyệt/từ chối đồng thời không thể cùng hoàn tiền.
        WithdrawalRequest request = withdrawalRepository
            .findByIdForUpdate(withdrawalId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu rút"));
        Wallet wallet = lockWalletById(request.getWalletId())
            .filter(w -> user.getId().equals(w.getUserId()))
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu rút"));
        if (!WITHDRAWAL_PENDING.equals(request.getStatus())) {
            throw bad("Chỉ hủy được yêu cầu rút đang chờ xử lý", "withdrawalnotpending");
        }
        request.setStatus(WITHDRAWAL_CANCELLED);
        request.setProcessedAt(Instant.now());
        withdrawalRepository.save(request);
        wallet.setCoinBalance(nz(wallet.getCoinBalance()).add(request.getAmount()));
        walletRepository.save(wallet);
        for (WalletTransaction tx : transactionRepository.findByWithdrawalRequestIdOrderByCreatedAtAscIdAsc(request.getId())) {
            if (STATUS_PENDING.equals(tx.getStatus())) {
                tx.setStatus(STATUS_CANCELLED);
                tx.setUpdatedAt(Instant.now());
                transactionRepository.save(tx);
            }
        }
        return withdrawalView(request, true);
    }

    /** Tài khoản ngân hàng dùng ở lần rút gần nhất, để điền sẵn form WAL-04 (chỉ chủ ví xem được). */
    public Map<String, Object> getLastBankAccount() {
        User user = getCurrentUser();
        Map<String, Object> data = new LinkedHashMap<>();
        walletRepository
            .findByUserId(user.getId())
            .flatMap(w ->
                withdrawalRepository
                    .findByWalletIdOrderByCreatedAtDescIdDesc(w.getId(), PageRequest.of(0, 1))
                    .stream()
                    .filter(r -> StringUtils.isNotBlank(r.getBankAccountNumber()))
                    .findFirst()
            )
            .ifPresent(r -> {
                data.put("bankName", r.getBankName());
                data.put("bankAccountNumber", r.getBankAccountNumber());
                data.put("bankAccountHolder", r.getBankAccountHolder());
            });
        return data;
    }

    private WithdrawalRequest findOwnWithdrawal(Long withdrawalId, Long userId) {
        Wallet wallet = walletRepository
            .findByUserId(userId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu rút"));
        return withdrawalRepository
            .findById(withdrawalId)
            .filter(w -> wallet.getId().equals(w.getWalletId()))
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu rút"));
    }

    private Map<String, Object> withdrawalView(WithdrawalRequest w, boolean withHistory) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("withdrawalId", w.getId());
        data.put("code", "WD-" + w.getId());
        data.put("amount", w.getAmount());
        data.put("status", w.getStatus());
        data.put("bankName", w.getBankName());
        data.put("bankAccountMasked", maskAccount(w.getBankAccountNumber()));
        data.put("bankAccountHolder", w.getBankAccountHolder());
        data.put("rejectReason", w.getRejectReason());
        data.put("createdAt", w.getCreatedAt());
        data.put("processedAt", w.getProcessedAt());
        if (withHistory) {
            data.put(
                "transactions",
                toTransactionItems(transactionRepository.findByWithdrawalRequestIdOrderByCreatedAtAscIdAsc(w.getId()))
            );
        }
        return data;
    }

    // ------------------------------------------------------------------ WAL-05 / WAL-06 Lịch sử, chi tiết

    public PageResponseDTO<Map<String, Object>> listTransactions(
        String type,
        String status,
        LocalDate from,
        LocalDate to,
        int page,
        int size
    ) {
        User user = getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = clampSize(size);
        if (from != null && to != null && from.isAfter(to)) {
            throw bad("Ngày bắt đầu phải trước ngày kết thúc", "daterangeinvalid");
        }
        Wallet wallet = walletRepository.findByUserId(user.getId()).orElse(null);
        if (wallet == null) {
            return new PageResponseDTO<>(List.of(), 0, safePage, safeSize);
        }
        List<String> types = null;
        if (StringUtils.isNotBlank(type) && !"ALL".equalsIgnoreCase(type)) {
            String key = type.trim().toUpperCase(Locale.ROOT);
            types = TYPE_GROUPS.containsKey(key) ? TYPE_GROUPS.get(key) : List.of(key);
        }
        String statusFilter = StringUtils.isBlank(status) || "ALL".equalsIgnoreCase(status) ? null : status.trim().toUpperCase(Locale.ROOT);
        final List<String> typeFilter = types;
        Long walletId = wallet.getId();
        Specification<WalletTransaction> spec = (root, query, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            ps.add(cb.equal(root.get("walletId"), walletId));
            if (typeFilter != null) {
                ps.add(root.get("transactionType").in(typeFilter));
            }
            if (statusFilter != null) {
                ps.add(cb.equal(root.get("status"), statusFilter));
            }
            if (from != null) {
                ps.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from.atStartOfDay(ZONE).toInstant()));
            }
            if (to != null) {
                ps.add(cb.lessThan(root.get("createdAt"), to.plusDays(1).atStartOfDay(ZONE).toInstant()));
            }
            return cb.and(ps.toArray(Predicate[]::new));
        };
        Page<WalletTransaction> result = transactionRepository.findAll(
            spec,
            PageRequest.of(safePage, safeSize, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")))
        );
        return new PageResponseDTO<>(toTransactionItems(result.getContent()), result.getTotalElements(), safePage, safeSize);
    }

    public Map<String, Object> getTransaction(Long transactionId) {
        User user = getCurrentUser();
        Wallet wallet = walletRepository
            .findByUserId(user.getId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch"));
        WalletTransaction tx = transactionRepository
            .findById(transactionId)
            .filter(t -> wallet.getId().equals(t.getWalletId()))
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch"));
        Map<String, Object> data = toTransactionItems(List.of(tx)).get(0);
        if (tx.getWithdrawalRequestId() != null) {
            withdrawalRepository.findById(tx.getWithdrawalRequestId()).ifPresent(w -> data.put("withdrawal", withdrawalView(w, false)));
        }
        if (tx.getGateway() != null) {
            PaymentGateway gateway = gateways.get(tx.getGateway());
            data.put("gatewayName", gateway != null ? gateway.displayName() : tx.getGateway());
        }
        return data;
    }

    // ------------------------------------------------------------------ Mapping

    List<Map<String, Object>> toTransactionItems(List<WalletTransaction> txs) {
        if (txs.isEmpty()) {
            return List.of();
        }
        Set<Long> depositIds = txs.stream().map(WalletTransaction::getDepositId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Deposit> depositById = depositRepository
            .findAllById(depositIds)
            .stream()
            .collect(Collectors.toMap(Deposit::getId, Function.identity()));
        Set<Long> paymentIds = txs.stream().map(WalletTransaction::getPaymentId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Payment> paymentById = paymentRepository
            .findAllById(paymentIds)
            .stream()
            .collect(Collectors.toMap(Payment::getId, Function.identity()));
        return txs
            .stream()
            .map(t -> toTransactionItem(t, depositById, paymentById))
            .toList();
    }

    private Map<String, Object> toTransactionItem(WalletTransaction t, Map<Long, Deposit> depositById, Map<Long, Payment> paymentById) {
        boolean credit = CREDIT_TYPES.contains(t.getTransactionType());
        boolean affectsBalance = !TYPE_DEPOSIT_DEDUCT.equals(t.getTransactionType());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("transactionId", t.getId());
        item.put("code", "TX-" + t.getId());
        item.put("type", t.getTransactionType());
        item.put("direction", credit ? "IN" : "OUT");
        item.put("amount", t.getAmount());
        item.put("signedAmount", affectsBalance ? (credit ? t.getAmount() : nz(t.getAmount()).negate()) : BigDecimal.ZERO);
        item.put("status", t.getStatus());
        item.put("referenceCode", t.getReferenceCode());
        item.put("gateway", t.getGateway());
        item.put("description", t.getDescription());
        item.put("createdAt", t.getCreatedAt());
        item.put("updatedAt", t.getUpdatedAt() != null ? t.getUpdatedAt() : t.getCreatedAt());
        item.put("depositId", t.getDepositId());
        item.put("withdrawalId", t.getWithdrawalRequestId());
        item.put("paymentId", t.getPaymentId());
        Deposit deposit = t.getDepositId() != null ? depositById.get(t.getDepositId()) : null;
        item.put("auctionId", deposit != null ? deposit.getAuctionId() : null);
        Payment payment = t.getPaymentId() != null ? paymentById.get(t.getPaymentId()) : null;
        item.put("orderId", payment != null ? payment.getOrderId() : null);
        return item;
    }

    private Map<String, Object> depositBrief(Deposit d) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("depositId", d.getId());
        item.put("auctionId", d.getAuctionId());
        item.put("amount", d.getAmount());
        item.put("status", d.getStatus());
        auctionRepository.findById(d.getAuctionId()).ifPresent(a -> {
            item.put("auctionStatus", a.getStatus());
            Product product = a.getProduct();
            item.put("productName", product != null ? ProductInfoFormat.parse(product.getProductInformation()).name() : null);
        });
        return item;
    }

    // ------------------------------------------------------------------ Helpers dùng chung với AuctionDepositService

    User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> bad("Tài khoản người dùng không tồn tại", "usernotfound"));
    }

    @Transactional
    Wallet getOrCreateWallet(Long userId) {
        return walletRepository.findByUserId(userId).orElseGet(() -> {
            Wallet wallet = new Wallet();
            wallet.setUserId(userId);
            wallet.setCoinBalance(BigDecimal.ZERO);
            return walletRepository.saveAndFlush(wallet);
        });
    }

    /**
     * Khóa dòng ví (SELECT … FOR UPDATE) trước khi thay đổi số dư; tạo ví nếu chưa có.
     * Luôn trả về trạng thái mới nhất của ví (xem {@link #refreshLocked}).
     */
    @Transactional
    Wallet lockWallet(Long userId) {
        return lockExistingWalletByUserId(userId).orElseGet(() -> {
            getOrCreateWallet(userId);
            return lockExistingWalletByUserId(userId).orElseThrow();
        });
    }

    /** Khóa ví theo userId nếu đã tồn tại (không tạo mới), trả về trạng thái mới nhất. */
    Optional<Wallet> lockExistingWalletByUserId(Long userId) {
        return walletRepository.findByUserIdForUpdate(userId).map(this::refreshLocked);
    }

    /** Khóa ví theo id, trả về trạng thái mới nhất. */
    Optional<Wallet> lockWalletById(Long walletId) {
        return walletRepository.findByIdForUpdate(walletId).map(this::refreshLocked);
    }

    /**
     * Nếu ví đã được nạp trước đó trong cùng persistence context (vd. qua findByUserId/getOrCreateWallet), Hibernate trả lại
     * đúng instance cũ dù câu SELECT … FOR UPDATE đã chạy, nên số dư có thể là bản cũ. Sau khi đã giữ khóa dòng,
     * refresh để nạp lại số dư mới nhất từ DB trước khi cộng/trừ.
     */
    private Wallet refreshLocked(Wallet wallet) {
        if (entityManager != null && entityManager.contains(wallet)) {
            // Ghi các thay đổi đang chờ trước (nếu có) để refresh không làm mất chúng.
            entityManager.flush();
            entityManager.refresh(wallet);
        }
        return wallet;
    }

    void notifyQuietly(Long userId, String content) {
        try {
            notificationService.notify(userId, "WALLET", content);
        } catch (RuntimeException ignored) {
            // Thông báo không được làm hỏng giao dịch tài chính.
        }
    }

    static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    static String money(BigDecimal value) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%,d ₫", nz(value).setScale(0, RoundingMode.HALF_UP).longValue());
    }

    static BadRequestServiceException bad(String message, String key) {
        return new BadRequestServiceException(message, ENTITY_NAME, key);
    }

    private static BigDecimal requireWholeAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw bad("Số tiền không hợp lệ", "amountinvalid");
        }
        if (amount.stripTrailingZeros().scale() > 0) {
            throw bad("Số tiền phải là số nguyên (đơn vị ₫)", "amountnotwhole");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static int clampSize(int size) {
        return size <= 0 ? 10 : Math.min(size, 100);
    }

    static String maskAccount(String number) {
        if (StringUtils.isBlank(number)) {
            return null;
        }
        String digits = number.trim();
        return digits.length() <= 4 ? "****" : "****" + digits.substring(digits.length() - 4);
    }
}
