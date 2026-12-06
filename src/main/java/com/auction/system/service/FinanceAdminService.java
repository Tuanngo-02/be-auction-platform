package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class FinanceAdminService {

    private static final String ENTITY_NAME = "financeAdmin";

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final WithdrawalRequestRepository withdrawalRepository;
    private final DepositRepository depositRepository;
    private final PaymentRepository paymentRepository;
    private final AuctionOrderRepository orderRepository;
    private final AuctionRepository auctionRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final RefundRepository refundRepository;
    private final FeePolicyRepository feePolicyRepository;
    private final AbnormalTransactionAlertRepository abnormalAlertRepository;

    public FinanceAdminService(
        WalletRepository walletRepository,
        WalletTransactionRepository transactionRepository,
        WithdrawalRequestRepository withdrawalRepository,
        DepositRepository depositRepository,
        PaymentRepository paymentRepository,
        AuctionOrderRepository orderRepository,
        AuctionRepository auctionRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        ProductRepository productRepository,
        UserRepository userRepository,
        RefundRepository refundRepository,
        FeePolicyRepository feePolicyRepository,
        AbnormalTransactionAlertRepository abnormalAlertRepository
    ) {
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.withdrawalRepository = withdrawalRepository;
        this.depositRepository = depositRepository;
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.auctionRepository = auctionRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.refundRepository = refundRepository;
        this.feePolicyRepository = feePolicyRepository;
        this.abnormalAlertRepository = abnormalAlertRepository;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getFinanceOverview(String fromDate, String toDate) {
        Instant from = parseStartInstant(fromDate);
        Instant to = parseEndInstant(toDate);

        List<WalletTransaction> txs = transactionRepository.findAll();
        BigDecimal totalTopup = txs
            .stream()
            .filter(t -> "TOPUP".equalsIgnoreCase(t.getTransactionType()) && "SUCCESS".equalsIgnoreCase(t.getStatus()))
            .filter(t -> inRange(t.getCreatedAt(), from, to))
            .map(WalletTransaction::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<WithdrawalRequest> withdrawals = withdrawalRepository.findAll();
        BigDecimal totalWithdraw = withdrawals
            .stream()
            .filter(w -> "APPROVED".equalsIgnoreCase(w.getStatus()))
            .filter(w -> inRange(w.getCreatedAt(), from, to))
            .map(WithdrawalRequest::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalEscrow = depositRepository
            .findAll()
            .stream()
            .filter(d -> "LOCKED".equalsIgnoreCase(d.getStatus()))
            .map(Deposit::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        FeePolicy policy = getOrDefaultFeePolicy();
        BigDecimal feeRate = policy.getServiceFeePercent().divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP);
        BigDecimal totalPaidVolume = paymentRepository
            .findAll()
            .stream()
            .filter(p -> isPaidStatus(p.getPaymentStatus()))
            .filter(p -> inRange(p.getCreatedAt(), from, to))
            .map(Payment::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalRevenue = totalPaidVolume.multiply(feeRate).setScale(0, RoundingMode.HALF_UP);

        long pendingWithdrawals = withdrawals
            .stream()
            .filter(w -> "PENDING".equalsIgnoreCase(w.getStatus()))
            .count();
        long pendingRefunds = refundRepository
            .findAll()
            .stream()
            .filter(r -> "PENDING".equalsIgnoreCase(r.getStatus()))
            .count();
        long openAbnormalAlerts = abnormalAlertRepository
            .findAll()
            .stream()
            .filter(a -> "OPEN".equalsIgnoreCase(a.getStatus()))
            .count();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("totalDeposit", totalTopup);
        data.put("totalWithdraw", totalWithdraw);
        data.put("totalEscrow", totalEscrow);
        data.put("totalRevenue", totalRevenue);
        data.put("totalPaidVolume", totalPaidVolume);
        data.put("pendingWithdrawals", pendingWithdrawals);
        data.put("pendingRefunds", pendingRefunds);
        data.put("openAbnormalAlerts", openAbnormalAlerts);
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTopupTransactions(Long userId, String status, String q, int page, int size) {
        List<WalletTransaction> all = transactionRepository.findAll(
            Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );
        Map<Long, Wallet> walletById = walletMap();
        Map<Long, User> userById = userMap();
        String kw = normalizeQuery(q);

        List<Map<String, Object>> filtered = new ArrayList<>();
        for (WalletTransaction t : all) {
            if (!"TOPUP".equalsIgnoreCase(t.getTransactionType())) {
                continue;
            }
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(t.getStatus())) {
                continue;
            }
            Wallet w = walletById.get(t.getWalletId());
            if (userId != null && (w == null || !userId.equals(w.getUserId()))) {
                continue;
            }
            User u = w != null ? userById.get(w.getUserId()) : null;
            Map<String, Object> item = toTransactionItem(t, w, u);
            if (
                !matchesQuery(
                    kw,
                    "#TX-" + t.getId(),
                    t.getReferenceCode(),
                    t.getGateway(),
                    t.getDescription(),
                    item.get("userName"),
                    w != null ? w.getUserId() : null
                )
            ) {
                continue;
            }
            filtered.add(item);
        }
        return paginateList(filtered, page, size);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getWithdrawalRequests(String status, String q, int page, int size) {
        List<WithdrawalRequest> all = withdrawalRepository.findAll(
            Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );
        Map<Long, Wallet> walletById = walletMap();
        Map<Long, User> userById = userMap();
        String kw = normalizeQuery(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (WithdrawalRequest w : all) {
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(w.getStatus())) {
                continue;
            }
            Wallet wallet = walletById.get(w.getWalletId());
            User user = wallet != null ? userById.get(wallet.getUserId()) : null;
            Map<String, Object> item = toWithdrawalItem(w, wallet, user);
            if (
                !matchesQuery(
                    kw,
                    "#WD-" + w.getId(),
                    item.get("userName"),
                    w.getBankName(),
                    w.getBankAccountNumber(),
                    w.getBankAccountHolder(),
                    wallet != null ? wallet.getUserId() : null
                )
            ) {
                continue;
            }
            items.add(item);
        }
        return paginateList(items, page, size);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getWithdrawalDetail(Long withdrawalId) {
        WithdrawalRequest w = withdrawalRepository
            .findById(withdrawalId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu rút tiền"));
        Wallet wallet = walletRepository.findById(w.getWalletId()).orElse(null);
        User user = wallet != null ? userRepository.findById(wallet.getUserId()).orElse(null) : null;

        Map<String, Object> data = toWithdrawalItem(w, wallet, user);
        Map<String, Object> userSummary = new LinkedHashMap<>();
        if (user != null) {
            userSummary.put("userId", user.getId());
            userSummary.put("fullName", StringUtils.defaultIfBlank(user.getFullName(), user.getLogin()));
            userSummary.put("email", user.getEmail());
            userSummary.put("phone", user.getPhone());
        }
        userSummary.put("availableBalance", wallet != null ? wallet.getCoinBalance() : BigDecimal.ZERO);
        data.put("user", userSummary);
        return data;
    }

    public Map<String, Object> processWithdrawalRequest(Long withdrawalId, String action, String rejectReason) {
        // Khóa dòng yêu cầu rút rồi mới kiểm tra PENDING: duyệt/từ chối/hủy đồng thời không thể cùng xử lý một yêu cầu.
        WithdrawalRequest w = withdrawalRepository
            .findByIdForUpdate(withdrawalId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu rút tiền"));
        if (!"PENDING".equalsIgnoreCase(w.getStatus())) {
            throw new BadRequestServiceException("Yêu cầu rút tiền đã được xử lý trước đó", ENTITY_NAME, "alreadyprocessed");
        }

        String normalizedAction = StringUtils.trimToEmpty(action).toUpperCase(Locale.ROOT);
        if (!"APPROVE".equals(normalizedAction) && !"REJECT".equals(normalizedAction)) {
            throw new BadRequestServiceException("Hành động phải là APPROVE hoặc REJECT", ENTITY_NAME, "invalidaction");
        }

        Instant now = Instant.now();
        List<WalletTransaction> linkedTxs = transactionRepository.findByWithdrawalRequestIdOrderByCreatedAtAscIdAsc(w.getId());

        if ("APPROVE".equals(normalizedAction)) {
            w.setStatus("APPROVED");
            w.setProcessedAt(now);
            withdrawalRepository.save(w);
            for (WalletTransaction tx : linkedTxs) {
                tx.setStatus("SUCCESS");
                tx.setUpdatedAt(now);
                transactionRepository.save(tx);
            }
        } else {
            String reason = StringUtils.defaultIfBlank(StringUtils.trimToNull(rejectReason), "Từ chối bởi Finance Admin");
            w.setStatus("REJECTED");
            w.setRejectReason(reason);
            w.setProcessedAt(now);
            withdrawalRepository.save(w);

            Wallet wallet = walletRepository
                .findByIdForUpdate(w.getWalletId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ví người dùng"));
            wallet.setCoinBalance(wallet.getCoinBalance().add(w.getAmount()));
            walletRepository.save(wallet);

            for (WalletTransaction tx : linkedTxs) {
                tx.setStatus("FAILED");
                tx.setUpdatedAt(now);
                transactionRepository.save(tx);
            }

            WalletTransaction refundTx = new WalletTransaction();
            refundTx.setWalletId(wallet.getId());
            refundTx.setWithdrawalRequestId(w.getId());
            refundTx.setTransactionType("WITHDRAWAL_REFUND");
            refundTx.setAmount(w.getAmount());
            refundTx.setStatus("SUCCESS");
            refundTx.setDescription("Hoàn trả số dư do từ chối rút tiền #WD-" + w.getId());
            refundTx.setCreatedAt(now);
            transactionRepository.save(refundTx);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("withdrawalId", w.getId());
        res.put("status", w.getStatus());
        res.put("rejectReason", w.getRejectReason());
        res.put("processedAt", w.getProcessedAt());
        return res;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getDeposits(Long auctionId, Long userId, String status, String q, int page, int size) {
        List<Deposit> all = depositRepository.findAll(Sort.by(Sort.Direction.DESC, "id"));
        Map<Long, User> userById = userMap();
        Map<Long, Auction> auctionById = auctionRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        String kw = normalizeQuery(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Deposit d : all) {
            if (auctionId != null && !auctionId.equals(d.getAuctionId())) {
                continue;
            }
            if (userId != null && !userId.equals(d.getBidderId())) {
                continue;
            }
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(d.getStatus())) {
                continue;
            }
            User u = userById.get(d.getBidderId());
            Auction a = auctionById.get(d.getAuctionId());
            Map<String, Object> item = toDepositItem(d, u, a);
            if (!matchesQuery(kw, "#DEP-" + d.getId(), "#AUC-" + d.getAuctionId(), item.get("bidderName"), d.getBidderId())) {
                continue;
            }
            items.add(item);
        }
        return paginateList(items, page, size);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getDepositDetail(Long depositId) {
        Deposit d = depositRepository.findById(depositId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khoản tiền cọc"));
        User u = userRepository.findById(d.getBidderId()).orElse(null);
        Auction a = auctionRepository.findById(d.getAuctionId()).orElse(null);
        Map<String, Object> data = toDepositItem(d, u, a);
        data.put("transactions", transactionRepository.findByDepositIdInOrderByCreatedAtAscIdAsc(List.of(d.getId())));
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAuctionPayments(Long auctionId, String status, String q, int page, int size) {
        List<Payment> all = paymentRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Map<Long, AuctionOrder> orderById = orderRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(AuctionOrder::getId, Function.identity()));
        String kw = normalizeQuery(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Payment p : all) {
            AuctionOrder order = orderById.get(p.getOrderId());
            if (auctionId != null && (order == null || !auctionId.equals(order.getAuctionId()))) {
                continue;
            }
            String normStatus = normalizePaymentStatus(p.getPaymentStatus());
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(normStatus)) {
                continue;
            }
            Long aucId = order != null ? order.getAuctionId() : null;
            String ordStatus = order != null ? order.getOrderStatus() : null;
            if (!matchesQuery(kw, "#PAY-" + p.getId(), "#ORD-" + p.getOrderId(), aucId != null ? "#AUC-" + aucId : null, ordStatus)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("paymentId", p.getId());
            row.put("orderId", p.getOrderId());
            row.put("auctionId", aucId);
            row.put("orderStatus", ordStatus);
            row.put("amount", p.getAmount());
            row.put("status", normStatus);
            row.put("createdAt", p.getCreatedAt());
            items.add(row);
        }
        return paginateList(items, page, size);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getPaymentDetailAdmin(Long paymentId) {
        Payment p = paymentRepository
            .findById(paymentId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy giao dịch thanh toán"));
        AuctionOrder order = orderRepository.findById(p.getOrderId()).orElse(null);

        BigDecimal winningPrice = BigDecimal.ZERO;
        BigDecimal depositDeducted = BigDecimal.ZERO;
        String bidderName = null;
        if (order != null) {
            Optional<AuctionResult> resOpt = auctionResultRepository.findById(order.getAuctionId());
            if (resOpt.isPresent() && resOpt.orElseThrow().getWinningBidId() != null) {
                Bid winBid = bidRepository.findById(resOpt.orElseThrow().getWinningBidId()).orElse(null);
                if (winBid != null) {
                    winningPrice = winBid.getBidAmount();
                    bidderName = userRepository
                        .findById(winBid.getBidderId())
                        .map(u -> StringUtils.defaultIfBlank(u.getFullName(), u.getLogin()))
                        .orElse(null);
                    depositDeducted = depositRepository
                        .findTopByAuctionIdAndBidderIdOrderByIdDesc(order.getAuctionId(), winBid.getBidderId())
                        .map(Deposit::getAmount)
                        .orElse(BigDecimal.ZERO);
                }
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", p.getId());
        data.put("orderId", p.getOrderId());
        data.put("auctionId", order != null ? order.getAuctionId() : null);
        data.put("orderStatus", order != null ? order.getOrderStatus() : null);
        data.put("status", normalizePaymentStatus(p.getPaymentStatus()));
        data.put("bidderName", bidderName);
        data.put("winningPrice", winningPrice);
        data.put("depositDeducted", depositDeducted);
        data.put("finalPaid", p.getAmount());
        data.put("createdAt", p.getCreatedAt());
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRevenueAndFees(String fromDate, String toDate, String feeType) {
        Instant from = parseStartInstant(fromDate);
        Instant to = parseEndInstant(toDate);
        FeePolicy policy = getOrDefaultFeePolicy();
        BigDecimal feeRate = policy.getServiceFeePercent().divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP);

        BigDecimal paidVolume = paymentRepository
            .findAll()
            .stream()
            .filter(p -> isPaidStatus(p.getPaymentStatus()))
            .filter(p -> inRange(p.getCreatedAt(), from, to))
            .map(Payment::getAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal serviceFeeAmount = paidVolume.multiply(feeRate).setScale(0, RoundingMode.HALF_UP);
        List<Map<String, Object>> breakdown = new ArrayList<>();
        if (StringUtils.isBlank(feeType) || "SERVICE_FEE".equalsIgnoreCase(feeType)) {
            breakdown.add(
                Map.of(
                    "type",
                    "SERVICE_FEE",
                    "label",
                    "Phí dịch vụ đấu giá (" + policy.getServiceFeePercent() + "%)",
                    "amount",
                    serviceFeeAmount
                )
            );
        }

        BigDecimal totalRevenue = breakdown
            .stream()
            .map(b -> (BigDecimal) b.get("amount"))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("totalRevenue", totalRevenue);
        data.put("totalPaidVolume", paidVolume);
        data.put("serviceFeePercent", policy.getServiceFeePercent());
        data.put("depositPercent", policy.getDepositPercent());
        data.put("breakdown", breakdown);
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getFeePolicy() {
        FeePolicy p = getOrDefaultFeePolicy();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", p.getId());
        data.put("serviceFeePercent", p.getServiceFeePercent());
        data.put("depositPercent", p.getDepositPercent());
        data.put("updatedAt", p.getUpdatedAt());
        return data;
    }

    public Map<String, Object> updateFeePolicy(BigDecimal serviceFeePercent, BigDecimal depositPercent) {
        if (
            serviceFeePercent == null ||
            serviceFeePercent.compareTo(BigDecimal.ZERO) < 0 ||
            serviceFeePercent.compareTo(new BigDecimal("50")) > 0
        ) {
            throw new BadRequestServiceException("Phí dịch vụ phải từ 0% đến 50%", ENTITY_NAME, "invalidservicefee");
        }
        if (
            depositPercent == null ||
            depositPercent.compareTo(new BigDecimal("1")) < 0 ||
            depositPercent.compareTo(new BigDecimal("100")) > 0
        ) {
            throw new BadRequestServiceException("Tỷ lệ đặt cọc phải từ 1% đến 100%", ENTITY_NAME, "invaliddepositpercent");
        }
        User admin = getCurrentUser();
        FeePolicy policy = feePolicyRepository.findTopByOrderByIdDesc().orElseGet(FeePolicy::new);
        policy.setServiceFeePercent(serviceFeePercent);
        policy.setDepositPercent(depositPercent);
        policy.setUpdatedBy(admin.getId());
        policy.setUpdatedAt(Instant.now());
        policy = feePolicyRepository.save(policy);
        return Map.of(
            "id",
            policy.getId(),
            "serviceFeePercent",
            policy.getServiceFeePercent(),
            "depositPercent",
            policy.getDepositPercent(),
            "updatedAt",
            policy.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAllTransactionsAdmin(String type, String status, Long userId, String q, int page, int size) {
        List<WalletTransaction> all = transactionRepository.findAll(
            Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );
        Map<Long, Wallet> walletById = walletMap();
        Map<Long, User> userById = userMap();
        String kw = normalizeQuery(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (WalletTransaction t : all) {
            if (StringUtils.isNotBlank(type) && !type.trim().equalsIgnoreCase(t.getTransactionType())) {
                continue;
            }
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(t.getStatus())) {
                continue;
            }
            Wallet w = walletById.get(t.getWalletId());
            if (userId != null && (w == null || !userId.equals(w.getUserId()))) {
                continue;
            }
            User u = w != null ? userById.get(w.getUserId()) : null;
            Map<String, Object> item = toTransactionItem(t, w, u);
            if (
                !matchesQuery(
                    kw,
                    "#TX-" + t.getId(),
                    t.getTransactionType(),
                    t.getGateway(),
                    t.getReferenceCode(),
                    t.getDescription(),
                    item.get("userName"),
                    w != null ? w.getUserId() : null
                )
            ) {
                continue;
            }
            items.add(item);
        }
        return paginateList(items, page, size);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAbnormalTransactions(String status, String q, int page, int size) {
        List<AbnormalTransactionAlert> all = abnormalAlertRepository.findAll(
            Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );
        Map<Long, WalletTransaction> txById = transactionRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(WalletTransaction::getId, Function.identity()));
        String kw = normalizeQuery(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AbnormalTransactionAlert a : all) {
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(a.getStatus())) {
                continue;
            }
            WalletTransaction tx = a.getTransactionId() != null ? txById.get(a.getTransactionId()) : null;
            if (
                !matchesQuery(
                    kw,
                    "#ALT-" + a.getId(),
                    a.getTransactionId() != null ? "#TX-" + a.getTransactionId() : null,
                    a.getReason(),
                    a.getResolution(),
                    a.getNote()
                )
            ) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("alertId", a.getId());
            row.put("transactionId", a.getTransactionId());
            row.put("transactionType", tx != null ? tx.getTransactionType() : null);
            row.put("amount", tx != null ? tx.getAmount() : null);
            row.put("reason", a.getReason());
            row.put("status", a.getStatus());
            row.put("resolution", a.getResolution());
            row.put("note", a.getNote());
            row.put("createdAt", a.getCreatedAt());
            row.put("processedAt", a.getProcessedAt());
            items.add(row);
        }
        return paginateList(items, page, size);
    }

    public Map<String, Object> processAbnormalTransaction(Long alertId, String resolution, String note) {
        AbnormalTransactionAlert alert = abnormalAlertRepository
            .findById(alertId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy cảnh báo giao dịch"));
        if (StringUtils.isBlank(resolution)) {
            throw new BadRequestServiceException("Vui lòng chọn hướng xử lý đối soát", ENTITY_NAME, "resolutionrequired");
        }
        User admin = getCurrentUser();
        alert.setStatus("RESOLVED");
        alert.setResolution(resolution.trim());
        alert.setNote(StringUtils.trimToNull(note));
        alert.setProcessedBy(admin.getId());
        alert.setProcessedAt(Instant.now());
        alert = abnormalAlertRepository.save(alert);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("alertId", alert.getId());
        res.put("status", alert.getStatus());
        res.put("resolution", alert.getResolution());
        res.put("note", alert.getNote());
        res.put("processedAt", alert.getProcessedAt());
        return res;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> generateFinancialReport(String reportType, String fromDate, String toDate) {
        Map<String, Object> overview = getFinanceOverview(fromDate, toDate);
        String csv =
            "Chi tieu,Gia tri (VND)\n" +
            "Tong nap tien," +
            overview.get("totalDeposit") +
            "\n" +
            "Tong rut tien," +
            overview.get("totalWithdraw") +
            "\n" +
            "Tong tien coc dang khoa," +
            overview.get("totalEscrow") +
            "\n" +
            "Tong gia tri thanh toan," +
            overview.get("totalPaidVolume") +
            "\n" +
            "Doanh thu phi dich vu," +
            overview.get("totalRevenue") +
            "\n";

        String base64 = Base64.getEncoder().encodeToString(csv.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reportType", StringUtils.defaultIfBlank(reportType, "MONTHLY"));
        data.put("fromDate", fromDate);
        data.put("toDate", toDate);
        data.put("fileName", "auctionhub-finance-report-" + LocalDate.now(ZoneOffset.UTC) + ".csv");
        data.put("fileUrl", "data:text/csv;charset=utf-8;base64," + base64);
        data.put("summary", overview);
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRefundRequestsAdmin(String status, String q, int page, int size) {
        List<Refund> all = refundRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Map<Long, Payment> paymentById = paymentRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(Payment::getId, Function.identity()));
        String kw = normalizeQuery(q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Refund r : all) {
            if (StringUtils.isNotBlank(status) && !status.trim().equalsIgnoreCase(r.getStatus())) {
                continue;
            }
            Payment p = paymentById.get(r.getPaymentId());
            Long ordId = p != null ? p.getOrderId() : null;
            if (!matchesQuery(kw, "#REF-" + r.getId(), "#PAY-" + r.getPaymentId(), ordId != null ? "#ORD-" + ordId : null, r.getReason())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("refundId", r.getId());
            row.put("paymentId", r.getPaymentId());
            row.put("orderId", ordId);
            row.put("amount", r.getAmount());
            row.put("status", r.getStatus());
            row.put("reason", r.getReason());
            row.put("createdAt", r.getCreatedAt());
            row.put("processedAt", r.getProcessedAt());
            items.add(row);
        }
        return paginateList(items, page, size);
    }

    public Map<String, Object> processRefundRequestAdmin(Long refundId, String action, String reason) {
        // Khóa dòng yêu cầu hoàn tiền rồi mới kiểm tra PENDING để tránh duyệt trùng.
        Refund refund = refundRepository
            .findByIdForUpdate(refundId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu hoàn tiền"));
        if (!"PENDING".equalsIgnoreCase(refund.getStatus())) {
            throw new BadRequestServiceException("Yêu cầu hoàn tiền đã được xử lý trước đó", ENTITY_NAME, "alreadyprocessed");
        }
        String normalizedAction = StringUtils.trimToEmpty(action).toUpperCase(Locale.ROOT);
        if (!"APPROVE".equals(normalizedAction) && !"REJECT".equals(normalizedAction)) {
            throw new BadRequestServiceException("Hành động phải là APPROVE hoặc REJECT", ENTITY_NAME, "invalidaction");
        }

        Instant now = Instant.now();
        refund.setReason(StringUtils.defaultIfBlank(StringUtils.trimToNull(reason), refund.getReason()));
        refund.setProcessedAt(now);

        if ("APPROVE".equals(normalizedAction)) {
            final BigDecimal refundAmount = refund.getAmount();
            Payment payment = paymentRepository
                .findById(refund.getPaymentId())
                .orElseThrow(() ->
                    new BadRequestServiceException("Không tìm thấy thanh toán của yêu cầu hoàn tiền", ENTITY_NAME, "paymentnotfound")
                );
            AuctionOrder order = orderRepository
                .findByIdForUpdate(payment.getOrderId())
                .orElseThrow(() ->
                    new BadRequestServiceException("Không tìm thấy đơn hàng của yêu cầu hoàn tiền", ENTITY_NAME, "ordernotfound")
                );
            if (!isPaidStatus(payment.getPaymentStatus())) {
                throw new BadRequestServiceException("Thanh toán chưa hoàn tất, không thể hoàn tiền", ENTITY_NAME, "paymentnotpaid");
            }
            // Tổng hoàn tiền đã duyệt cho cùng thanh toán không được vượt quá số tiền đã thanh toán.
            BigDecimal paidAmount = payment.getAmount() == null ? BigDecimal.ZERO : payment.getAmount();
            BigDecimal alreadyRefunded = refundRepository.sumAmountByPaymentIdAndStatus(payment.getId(), "APPROVED");
            BigDecimal refundable = paidAmount.subtract(alreadyRefunded == null ? BigDecimal.ZERO : alreadyRefunded);
            if (refundAmount == null || refundAmount.signum() <= 0 || refundAmount.compareTo(refundable) > 0) {
                throw new BadRequestServiceException(
                    "Số tiền hoàn không hợp lệ (tối đa còn có thể hoàn: " + refundable.max(BigDecimal.ZERO) + " VND)",
                    ENTITY_NAME,
                    "invalidrefundamount"
                );
            }
            Long buyerId = auctionResultRepository
                .findById(order.getAuctionId())
                .flatMap(ar -> ar.getWinningBidId() != null ? bidRepository.findById(ar.getWinningBidId()) : Optional.empty())
                .map(Bid::getBidderId)
                .orElseThrow(() ->
                    new BadRequestServiceException("Không xác định được người mua của đơn hàng", ENTITY_NAME, "buyernotfound")
                );
            Wallet w = walletRepository
                .findByUserIdForUpdate(buyerId)
                .orElseThrow(() ->
                    new BadRequestServiceException(
                        "Ví của người mua chưa được khởi tạo, không thể hoàn tiền",
                        ENTITY_NAME,
                        "walletnotfound"
                    )
                );

            w.setCoinBalance(w.getCoinBalance().add(refundAmount));
            walletRepository.save(w);
            WalletTransaction tx = new WalletTransaction();
            tx.setWalletId(w.getId());
            tx.setPaymentId(payment.getId());
            tx.setTransactionType("REFUND");
            tx.setAmount(refundAmount);
            tx.setStatus("SUCCESS");
            tx.setDescription("Hoàn tiền đơn hàng #ORD-" + order.getId());
            tx.setCreatedAt(now);
            transactionRepository.save(tx);

            order.setOrderStatus("REFUND");
            orderRepository.save(order);
            refund.setStatus("APPROVED");
        } else {
            refund.setStatus("REJECTED");
        }

        refund = refundRepository.save(refund);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("refundId", refund.getId());
        res.put("status", refund.getStatus());
        res.put("reason", refund.getReason());
        res.put("processedAt", refund.getProcessedAt());
        return res;
    }

    private Map<String, Object> toTransactionItem(WalletTransaction t, Wallet w, User u) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("transactionId", t.getId());
        row.put("walletId", t.getWalletId());
        row.put("userId", w != null ? w.getUserId() : null);
        row.put("userName", u != null ? StringUtils.defaultIfBlank(u.getFullName(), u.getLogin()) : null);
        row.put("type", t.getTransactionType());
        row.put("gateway", t.getGateway());
        row.put("referenceCode", t.getReferenceCode());
        row.put("amount", t.getAmount());
        row.put("status", t.getStatus());
        row.put("description", t.getDescription());
        row.put("createdAt", t.getCreatedAt());
        return row;
    }

    private Map<String, Object> toWithdrawalItem(WithdrawalRequest w, Wallet wallet, User user) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("withdrawalId", w.getId());
        row.put("walletId", w.getWalletId());
        row.put("userId", wallet != null ? wallet.getUserId() : null);
        row.put("userName", user != null ? StringUtils.defaultIfBlank(user.getFullName(), user.getLogin()) : null);
        row.put("amount", w.getAmount());
        row.put("bankName", w.getBankName());
        row.put("bankAccount", w.getBankAccountNumber());
        row.put("bankAccountHolder", w.getBankAccountHolder());
        row.put("status", w.getStatus());
        row.put("rejectReason", w.getRejectReason());
        row.put("createdAt", w.getCreatedAt());
        row.put("processedAt", w.getProcessedAt());
        return row;
    }

    private Map<String, Object> toDepositItem(Deposit d, User u, Auction a) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("depositId", d.getId());
        row.put("auctionId", d.getAuctionId());
        row.put("bidderId", d.getBidderId());
        row.put("bidderName", u != null ? StringUtils.defaultIfBlank(u.getFullName(), u.getLogin()) : null);
        row.put("amount", d.getAmount());
        row.put("status", d.getStatus());
        row.put("auctionStatus", a != null ? a.getStatus() : null);
        return row;
    }

    private FeePolicy getOrDefaultFeePolicy() {
        return feePolicyRepository.findTopByOrderByIdDesc().orElseGet(FeePolicy::new);
    }

    private Map<Long, Wallet> walletMap() {
        return walletRepository.findAll().stream().collect(Collectors.toMap(Wallet::getId, Function.identity()));
    }

    private Map<Long, User> userMap() {
        return userRepository.findAll().stream().collect(Collectors.toMap(User::getId, Function.identity()));
    }

    private boolean isPaidStatus(String status) {
        if (StringUtils.isBlank(status)) {
            return false;
        }
        String up = status.trim().toUpperCase(Locale.ROOT);
        return "PAID".equals(up) || "COMPLETED".equals(up) || "SUCCESS".equals(up);
    }

    private String normalizePaymentStatus(String status) {
        return isPaidStatus(status) ? "PAID" : "UNPAID";
    }

    private Instant parseStartInstant(String date) {
        if (StringUtils.isBlank(date)) {
            return null;
        }
        return LocalDate.parse(date.trim()).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private Instant parseEndInstant(String date) {
        if (StringUtils.isBlank(date)) {
            return null;
        }
        return LocalDate.parse(date.trim()).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private boolean inRange(Instant ts, Instant from, Instant to) {
        if (ts == null) {
            return from == null && to == null;
        }
        if (from != null && ts.isBefore(from)) {
            return false;
        }
        return to == null || ts.isBefore(to);
    }

    private Map<String, Object> paginateList(List<Map<String, Object>> all, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, size);
        int total = all.size();
        int fromIdx = Math.min(safePage * safeSize, total);
        int toIdx = Math.min(fromIdx + safeSize, total);
        int totalPages = (int) Math.ceil((double) total / safeSize);
        return pageResponse(all.subList(fromIdx, toIdx), safePage, safeSize, total, totalPages);
    }

    private Map<String, Object> pageResponse(List<Map<String, Object>> items, int page, int size, long totalElements, int totalPages) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("page", page);
        data.put("size", size);
        data.put("totalElements", totalElements);
        data.put("totalPages", totalPages);
        return data;
    }

    private String normalizeQuery(String q) {
        return StringUtils.isBlank(q) ? null : q.trim().toLowerCase(Locale.ROOT);
    }

    private boolean matchesQuery(String kw, Object... fields) {
        if (kw == null) {
            return true;
        }
        for (Object f : fields) {
            if (f != null && f.toString().toLowerCase(Locale.ROOT).contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
    }
}
