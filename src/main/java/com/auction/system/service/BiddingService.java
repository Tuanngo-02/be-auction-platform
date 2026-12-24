package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PlaceBidMessageDTO;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Transactional
public class BiddingService {

    private static final String ENTITY_NAME = "bidding";
    private static final long AUTO_EXTEND_WINDOW_SECONDS = 120L;

    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final AuctionParticipationRepository participationRepository;
    private final DepositRepository depositRepository;
    private final BidRepository bidRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final PaymentRepository paymentRepository;
    private final ProductImageRepository productImageRepository;
    private final RedissonClient redissonClient;
    private final SimpMessagingTemplate messagingTemplate;
    private final TransactionTemplate transactionTemplate;
    private final PublicAuctionService publicAuctionService;
    private final BidMetrics bidMetrics;

    public BiddingService(
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        AuctionParticipationRepository participationRepository,
        DepositRepository depositRepository,
        BidRepository bidRepository,
        AuctionResultRepository auctionResultRepository,
        AuctionOrderRepository auctionOrderRepository,
        WalletRepository walletRepository,
        WalletTransactionRepository walletTransactionRepository,
        NotificationRepository notificationRepository,
        UserRepository userRepository,
        PaymentRepository paymentRepository,
        ProductImageRepository productImageRepository,
        RedissonClient redissonClient,
        SimpMessagingTemplate messagingTemplate,
        TransactionTemplate transactionTemplate,
        PublicAuctionService publicAuctionService,
        BidMetrics bidMetrics
    ) {
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.participationRepository = participationRepository;
        this.depositRepository = depositRepository;
        this.bidRepository = bidRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.paymentRepository = paymentRepository;
        this.productImageRepository = productImageRepository;
        this.redissonClient = redissonClient;
        this.messagingTemplate = messagingTemplate;
        this.transactionTemplate = transactionTemplate;
        this.publicAuctionService = publicAuctionService;
        this.bidMetrics = bidMetrics;
    }

    public Map<String, Object> registerForAuction(Long auctionId, boolean agreedToTerms) {
        if (!agreedToTerms) {
            throw new BadRequestServiceException("Bạn cần đồng ý với quy chế đấu giá để tham gia phiên", ENTITY_NAME, "termsnotaccepted");
        }
        User bidder = getCurrentUser();
        Auction auction = findAuctionOrThrow(auctionId);

        if (!"SCHEDULED".equalsIgnoreCase(auction.getStatus()) && !"ACTIVE".equalsIgnoreCase(auction.getStatus())) {
            throw new BadRequestServiceException("Phiên đấu giá không ở trạng thái cho phép đăng ký", ENTITY_NAME, "auctionnotopen");
        }
        if (auction.getEndAt() != null && auction.getEndAt().isBefore(Instant.now())) {
            throw new BadRequestServiceException("Phiên đấu giá đã kết thúc", ENTITY_NAME, "auctionended");
        }
        validateNotSeller(auction, bidder.getId());

        Optional<AuctionParticipation> existing = participationRepository.findByAuctionIdAndBidderId(auctionId, bidder.getId());
        if (existing.isPresent() && !"CANCELLED".equalsIgnoreCase(existing.orElseThrow().getEligibilityStatus())) {
            throw new BadRequestServiceException("Bạn đã đăng ký tham gia phiên đấu giá này", ENTITY_NAME, "alreadyregistered");
        }

        AuctionParticipation participation = existing.orElseGet(AuctionParticipation::new);
        participation.setAuctionId(auctionId);
        participation.setBidderId(bidder.getId());
        participation.setEligibilityStatus("PENDING_DEPOSIT");
        participation.setTermsAcceptedAt(Instant.now());
        participationRepository.save(participation);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", auctionId);
        data.put("bidderId", bidder.getId());
        data.put("eligibilityStatus", participation.getEligibilityStatus());
        return data;
    }

    public Map<String, Object> cancelAuctionRegistration(Long auctionId) {
        User bidder = getCurrentUser();
        Auction auction = findAuctionOrThrow(auctionId);

        AuctionParticipation participation = participationRepository
            .findByAuctionIdAndBidderId(auctionId, bidder.getId())
            .orElseThrow(() -> new BadRequestServiceException("Bạn chưa đăng ký tham gia phiên này", ENTITY_NAME, "notregistered"));

        if ("CANCELLED".equalsIgnoreCase(participation.getEligibilityStatus())) {
            throw new BadRequestServiceException("Đăng ký đã được hủy trước đó", ENTITY_NAME, "alreadycancelled");
        }
        if ("FINISHED".equalsIgnoreCase(auction.getStatus()) || "CANCELLED".equalsIgnoreCase(auction.getStatus())) {
            throw new BadRequestServiceException("Không thể hủy đăng ký khi phiên đã kết thúc hoặc bị hủy", ENTITY_NAME, "cannotcancel");
        }
        // Khóa ví như confirmDeposit: nếu người dùng đang đặt cọc song song thì chờ xong rồi mới kiểm tra khoản cọc.
        walletRepository.findByUserIdForUpdate(bidder.getId());
        if (depositRepository.existsByAuctionIdAndBidderIdAndStatus(auctionId, bidder.getId(), "LOCKED")) {
            throw new BadRequestServiceException(
                "Bạn đã đặt cọc nên không thể tự hủy tham gia, vui lòng gửi khiếu nại để được hỗ trợ",
                ENTITY_NAME,
                "depositlocked"
            );
        }
        if (bidRepository.existsByAuctionIdAndBidderId(auctionId, bidder.getId())) {
            throw new BadRequestServiceException("Không thể hủy đăng ký sau khi đã đặt giá", ENTITY_NAME, "alreadybid");
        }

        participation.setEligibilityStatus("CANCELLED");
        participationRepository.save(participation);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", auctionId);
        data.put("status", "CANCELLED");
        return data;
    }

    public Map<String, Object> confirmDeposit(Long auctionId, BigDecimal amount) {
        User bidder = getCurrentUser();
        Auction auction = findAuctionOrThrow(auctionId);

        if (!"SCHEDULED".equalsIgnoreCase(auction.getStatus()) && !"ACTIVE".equalsIgnoreCase(auction.getStatus())) {
            throw new BadRequestServiceException("Phiên đấu giá không cho phép đặt cọc", ENTITY_NAME, "auctionnotopen");
        }
        validateNotSeller(auction, bidder.getId());

        AuctionParticipation participation = participationRepository
            .findByAuctionIdAndBidderId(auctionId, bidder.getId())
            .orElseThrow(() ->
                new BadRequestServiceException("Vui lòng đăng ký tham gia phiên trước khi đặt cọc", ENTITY_NAME, "notregistered")
            );

        if ("CANCELLED".equalsIgnoreCase(participation.getEligibilityStatus())) {
            throw new BadRequestServiceException("Đăng ký tham gia đã bị hủy", ENTITY_NAME, "registrationcancelled");
        }
        // Dùng chung công thức với AuctionDepositService (làm tròn lên) để số cọc hiển thị và số cọc bị khóa luôn khớp.
        BigDecimal requiredDeposit = AuctionDepositService.requiredDeposit(auction);
        if (amount != null && amount.compareTo(requiredDeposit) != 0) {
            throw new BadRequestServiceException(
                "Số tiền đặt cọc phải bằng 10% giá khởi điểm (" + requiredDeposit + " VNĐ)",
                ENTITY_NAME,
                "invaliddepositamount"
            );
        }
        BigDecimal depositAmount = requiredDeposit;

        // Khóa ví (FOR UPDATE) TRƯỚC khi kiểm tra "đã cọc": hai request song song của cùng người dùng chạy tuần tự,
        // request sau đọc lại được khoản cọc request trước vừa commit và bị từ chối, không khóa cọc hai lần.
        Wallet wallet = walletRepository
            .findByUserIdForUpdate(bidder.getId())
            .orElseThrow(() -> new BadRequestServiceException("Ví người dùng chưa được khởi tạo", ENTITY_NAME, "walletnotfound"));

        Optional<Deposit> existingDeposit = depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(auctionId, bidder.getId());
        if (existingDeposit.isPresent() && "LOCKED".equalsIgnoreCase(existingDeposit.orElseThrow().getStatus())) {
            throw new BadRequestServiceException("Bạn đã đặt cọc cho phiên đấu giá này", ENTITY_NAME, "alreadydeposited");
        }

        if (wallet.getCoinBalance().compareTo(depositAmount) < 0) {
            throw new BadRequestServiceException("Số dư ví không đủ để đặt cọc", ENTITY_NAME, "insufficientbalance");
        }

        wallet.setCoinBalance(wallet.getCoinBalance().subtract(depositAmount));
        walletRepository.save(wallet);

        Deposit deposit = new Deposit();
        deposit.setAuctionId(auctionId);
        deposit.setBidderId(bidder.getId());
        deposit.setAmount(depositAmount);
        deposit.setStatus("LOCKED");
        deposit = depositRepository.save(deposit);

        WalletTransaction tx = new WalletTransaction();
        tx.setWalletId(wallet.getId());
        tx.setDepositId(deposit.getId());
        tx.setTransactionType("DEPOSIT_LOCK");
        tx.setAmount(depositAmount);
        tx.setStatus("SUCCESS");
        tx.setCreatedAt(Instant.now());
        walletTransactionRepository.save(tx);

        participation.setEligibilityStatus("ELIGIBLE");
        participationRepository.save(participation);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("depositId", deposit.getId());
        data.put("amount", deposit.getAmount());
        data.put("status", deposit.getStatus());
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getMyParticipatedAuctions(String status, int page, int size) {
        User bidder = getCurrentUser();
        List<AuctionParticipation> all = participationRepository.findByBidderId(bidder.getId());

        List<AuctionParticipation> filtered = all
            .stream()
            .filter(p -> status == null || status.isBlank() || status.equalsIgnoreCase(p.getEligibilityStatus()))
            .sorted(Comparator.comparing(AuctionParticipation::getAuctionId).reversed())
            .toList();

        int fromIndex = Math.min(page * size, filtered.size());
        int toIndex = Math.min(fromIndex + size, filtered.size());
        List<AuctionParticipation> paged = filtered.subList(fromIndex, toIndex);

        List<Long> auctionIds = paged.stream().map(AuctionParticipation::getAuctionId).toList();
        Map<Long, Map<String, Object>> cardsByAuction = auctionIds.isEmpty()
            ? Map.of()
            : publicAuctionService
                  .buildAuctionCards(auctionRepository.findAllById(auctionIds))
                  .stream()
                  .collect(Collectors.toMap(card -> (Long) card.get("auctionId"), Function.identity()));

        Map<Long, Deposit> depositsByAuction = auctionIds.isEmpty()
            ? Map.of()
            : depositRepository
                  .findByBidderIdAndAuctionIdIn(bidder.getId(), auctionIds)
                  .stream()
                  .collect(Collectors.toMap(Deposit::getAuctionId, Function.identity(), (a, b) -> b));

        List<Map<String, Object>> items = new ArrayList<>();
        for (AuctionParticipation p : paged) {
            Map<String, Object> card = cardsByAuction.getOrDefault(p.getAuctionId(), Map.of());
            Deposit deposit = depositsByAuction.get(p.getAuctionId());

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("auctionId", p.getAuctionId());
            item.put("productTitle", card.get("productTitle"));
            item.put("imageUrl", card.get("imageUrl"));
            item.put("categoryName", card.get("categoryName"));
            item.put("currentPrice", card.get("currentPrice"));
            item.put("bidCount", card.get("bidCount"));
            item.put("startAt", card.get("startAt"));
            item.put("endAt", card.get("endAt"));
            item.put("auctionStatus", card.get("status"));
            item.put("depositStatus", deposit != null ? deposit.getStatus() : "NONE");
            item.put("eligibilityStatus", p.getEligibilityStatus());
            items.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("total", filtered.size());
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getMyBidHistory(Long auctionId) {
        User bidder = getCurrentUser();
        List<Bid> bids =
            auctionId != null
                ? bidRepository.findByAuctionIdAndBidderIdOrderByPlacedAtDescIdDesc(auctionId, bidder.getId())
                : bidRepository.findByBidderIdOrderByPlacedAtDescIdDesc(bidder.getId());

        List<Map<String, Object>> items = bids
            .stream()
            .map(b -> toBidItem(b, true))
            .toList();
        return Map.of("items", items);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getAuctionBidsForUser(Long auctionId) {
        User bidder = getCurrentUser();
        findAuctionOrThrow(auctionId);
        return bidRepository
            .findByAuctionIdAndBidderIdOrderByPlacedAtDescIdDesc(auctionId, bidder.getId())
            .stream()
            .map(b -> toBidItem(b, false))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getMyAuctionResults() {
        User bidder = getCurrentUser();
        List<AuctionParticipation> participations = participationRepository.findByBidderId(bidder.getId());
        List<Long> auctionIds = participations.stream().map(AuctionParticipation::getAuctionId).distinct().toList();
        if (auctionIds.isEmpty()) {
            return List.of();
        }

        Map<Long, AuctionResult> resultsByAuction = auctionResultRepository
            .findAllById(auctionIds)
            .stream()
            .collect(Collectors.toMap(AuctionResult::getAuctionId, Function.identity()));

        List<Long> winningBidIds = resultsByAuction
            .values()
            .stream()
            .map(AuctionResult::getWinningBidId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        Map<Long, Bid> winningBidsById = winningBidIds.isEmpty()
            ? Map.of()
            : bidRepository.findAllById(winningBidIds).stream().collect(Collectors.toMap(Bid::getId, Function.identity()));

        // Nạp theo lô (tránh N+1): phiên, sản phẩm, ảnh, người bán, đơn hàng, thanh toán, cọc.
        List<Long> resultAuctionIds = auctionIds.stream().filter(resultsByAuction::containsKey).toList();
        if (resultAuctionIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Auction> auctionsById = auctionRepository
            .findAllById(resultAuctionIds)
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        List<Long> productIds = auctionsById.values().stream().map(Auction::getProductId).filter(Objects::nonNull).distinct().toList();
        Map<Long, Product> productsById = productIds.isEmpty()
            ? Map.of()
            : productRepository.findAllById(productIds).stream().collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<Long, String> firstImageByProduct = new HashMap<>();
        if (!productIds.isEmpty()) {
            for (ProductImage img : productImageRepository.findByProductIdInOrderByIdAsc(productIds)) {
                firstImageByProduct.putIfAbsent(img.getProductId(), img.getImageUrl());
            }
        }
        List<Long> sellerIds = productsById.values().stream().map(Product::getSellerId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> sellerNames = new HashMap<>();
        if (!sellerIds.isEmpty()) {
            for (User u : userRepository.findAllById(sellerIds)) {
                sellerNames.put(u.getId(), org.apache.commons.lang3.StringUtils.defaultIfBlank(u.getFullName(), u.getLogin()));
            }
        }
        Map<Long, AuctionOrder> ordersByAuction = new HashMap<>();
        for (AuctionOrder o : auctionOrderRepository.findAll(
            (org.springframework.data.jpa.domain.Specification<AuctionOrder>) (root, query, cb) ->
                root.get("auctionId").in(resultAuctionIds)
        )) {
            // Giữ đơn id nhỏ nhất, tương đương findByAuctionId khi (bất thường) có nhiều đơn.
            ordersByAuction.merge(o.getAuctionId(), o, (a, b) -> a.getId() <= b.getId() ? a : b);
        }
        List<Long> orderIds = ordersByAuction.values().stream().map(AuctionOrder::getId).toList();
        // Danh sách đã sắp xếp mới nhất trước: lấy bản ghi đầu tiên của mỗi đơn.
        Map<Long, Payment> latestPaymentByOrder = new HashMap<>();
        if (!orderIds.isEmpty()) {
            for (Payment pay : paymentRepository.findByOrderIdInOrderByCreatedAtDescIdDesc(orderIds)) {
                latestPaymentByOrder.putIfAbsent(pay.getOrderId(), pay);
            }
        }
        // Cọc mới nhất (id lớn nhất) của tôi trong từng phiên.
        Map<Long, Deposit> latestDepositByAuction = new HashMap<>();
        for (Deposit d : depositRepository.findByBidderIdAndAuctionIdIn(bidder.getId(), resultAuctionIds)) {
            latestDepositByAuction.merge(d.getAuctionId(), d, (a, b) -> a.getId() >= b.getId() ? a : b);
        }

        List<Map<String, Object>> response = new ArrayList<>();
        for (Long auctionId : resultAuctionIds) {
            AuctionResult result = resultsByAuction.get(auctionId);
            Bid winningBid = result.getWinningBidId() != null ? winningBidsById.get(result.getWinningBidId()) : null;
            boolean isWinner = winningBid != null && bidder.getId().equals(winningBid.getBidderId());
            Optional<AuctionOrder> orderOpt = Optional.ofNullable(ordersByAuction.get(auctionId));
            Auction auction = auctionsById.get(auctionId);
            Product product = auction != null ? productsById.get(auction.getProductId()) : null;
            String productTitle = product != null ? ProductInfoFormat.parse(product.getProductInformation()).name() : null;
            String imageUrl = product != null ? firstImageByProduct.get(product.getId()) : null;
            String sellerName = product != null ? sellerNames.get(product.getSellerId()) : null;

            BigDecimal lockedDeposit = Optional.ofNullable(latestDepositByAuction.get(auctionId))
                .filter(d -> "LOCKED".equalsIgnoreCase(d.getStatus()) || "APPLIED".equalsIgnoreCase(d.getStatus()))
                .map(Deposit::getAmount)
                .orElse(BigDecimal.ZERO);
            BigDecimal winningAmount = winningBid != null ? winningBid.getBidAmount() : null;
            BigDecimal payableAmount = winningAmount != null ? winningAmount.subtract(lockedDeposit).max(BigDecimal.ZERO) : null;

            String paymentStatus = null;
            String orderStatus = null;
            if (orderOpt.isPresent()) {
                AuctionOrder order = orderOpt.orElseThrow();
                Payment latestPayment = latestPaymentByOrder.get(order.getId());
                if (latestPayment != null) {
                    String rawPay = latestPayment.getPaymentStatus();
                    paymentStatus =
                        "PAID".equalsIgnoreCase(rawPay) || "COMPLETED".equalsIgnoreCase(rawPay) || "SUCCESS".equalsIgnoreCase(rawPay)
                            ? "PAID"
                            : "UNPAID";
                } else {
                    paymentStatus = "UNPAID";
                }
                String rawOrder = order.getOrderStatus();
                if ("PENDING_PAYMENT".equalsIgnoreCase(rawOrder) || "UNPAID".equalsIgnoreCase(rawOrder)) {
                    orderStatus = "PAID".equals(paymentStatus) ? "AWAITTING DELIVERY" : "UNPAID";
                } else if (
                    "WAITING_DELIVERY".equalsIgnoreCase(rawOrder) ||
                    "AWAITTING_DELIVERY".equalsIgnoreCase(rawOrder) ||
                    "PAID".equalsIgnoreCase(rawOrder)
                ) {
                    orderStatus = "AWAITTING DELIVERY";
                } else if (
                    "SHIPPING".equalsIgnoreCase(rawOrder) || "SHIPPED".equalsIgnoreCase(rawOrder) || "DELIVERY".equalsIgnoreCase(rawOrder)
                ) {
                    orderStatus = "DELIVERY";
                } else if ("DELIVERED".equalsIgnoreCase(rawOrder) || "COMPLETED".equalsIgnoreCase(rawOrder)) {
                    orderStatus = "COMPLETED";
                } else if (
                    "CANCELLED".equalsIgnoreCase(rawOrder) || "REFUNDED".equalsIgnoreCase(rawOrder) || "REFUND".equalsIgnoreCase(rawOrder)
                ) {
                    orderStatus = "REFUND";
                } else {
                    orderStatus = rawOrder;
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("auctionId", auctionId);
            row.put("isWinner", isWinner);
            row.put("winningBidAmount", winningAmount);
            row.put("startingPrice", auction != null ? auction.getStartingPrice() : null);
            row.put("lockedDeposit", lockedDeposit);
            row.put("payableAmount", payableAmount);
            row.put("productTitle", productTitle);
            row.put("imageUrl", imageUrl);
            row.put("sellerName", sellerName);
            row.put("closedAt", auction != null ? auction.getEndAt() : null);
            row.put("orderId", orderOpt.map(AuctionOrder::getId).orElse(null));
            row.put("orderStatus", orderStatus);
            row.put("paymentStatus", paymentStatus);
            response.add(row);
        }
        return response;
    }

    /**
     * Đặt giá realtime. Thứ tự bắt buộc: lấy khóa Redis -> chạy + COMMIT giao dịch -> nhả khóa.
     * Không được bọc cả hàm trong @Transactional: khi đó khóa được nhả trước lúc commit, lượt đặt giá kế tiếp
     * đọc giá cao nhất cũ và hai lượt cùng mức giá đều được chấp nhận.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void placeBidRealtime(Long auctionId, Principal principal, PlaceBidMessageDTO payload) {
        if (principal == null) {
            return;
        }
        long startedAt = System.nanoTime();
        String result = BidMetrics.ERROR;
        try {
            result = placeBidWithLock(auctionId, principal, payload);
        } finally {
            bidMetrics.record(result, Duration.ofNanos(System.nanoTime() - startedAt));
        }
    }

    /** Trả về {@link BidMetrics#ACCEPTED} hoặc mã lỗi đã gửi cho người đặt giá. */
    private String placeBidWithLock(Long auctionId, Principal principal, PlaceBidMessageDTO payload) {
        String username = principal.getName();
        User bidder = userRepository.findOneByLogin(username).orElse(null);
        if (bidder == null) {
            return sendBidError(username, auctionId, "USER_NOT_FOUND", "Không tìm thấy thông tin người dùng");
        }

        RLock lock = redissonClient.getLock("lock:auction:" + auctionId);
        boolean locked = false;
        try {
            locked = lock.tryLock(5, -1, TimeUnit.SECONDS);
            if (!locked) {
                return sendBidError(username, auctionId, "LOCK_TIMEOUT", "Hệ thống đang bận, vui lòng thử lại");
            }

            return transactionTemplate.execute(status -> placeBidInTransaction(auctionId, username, bidder, payload));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return sendBidError(username, auctionId, "INTERRUPTED", "Yêu cầu đặt giá bị gián đoạn");
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private String placeBidInTransaction(Long auctionId, String username, User bidder, PlaceBidMessageDTO payload) {
        // Khóa dòng auction trong DB: chặn ghi đè trạng thái do admin tạm dừng/hủy song song (admin cũng dùng FOR UPDATE).
        Auction auction = auctionRepository.findByIdForUpdate(auctionId).orElse(null);
        Instant now = Instant.now();
        if (
            auction == null ||
            !"ACTIVE".equalsIgnoreCase(auction.getStatus()) ||
            (auction.getEndAt() != null && auction.getEndAt().isBefore(now))
        ) {
            return sendBidError(username, auctionId, "AUCTION_NOT_ACTIVE", "Phiên đấu giá không còn hoạt động");
        }

        Product product = productRepository.findById(auction.getProductId()).orElse(null);
        if (product != null && bidder.getId().equals(product.getSellerId())) {
            return sendBidError(username, auctionId, "SELLER_CANNOT_BID", "Người bán không thể tự đặt giá vào phiên của mình");
        }

        Optional<AuctionParticipation> participation = participationRepository.findByAuctionIdAndBidderId(auctionId, bidder.getId());
        Optional<Deposit> deposit = depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(auctionId, bidder.getId());
        if (
            participation.isEmpty() ||
            !"ELIGIBLE".equalsIgnoreCase(participation.orElseThrow().getEligibilityStatus()) ||
            deposit.isEmpty() ||
            !"LOCKED".equalsIgnoreCase(deposit.orElseThrow().getStatus())
        ) {
            return sendBidError(username, auctionId, "DEPOSIT_REQUIRED", "Bạn cần đăng ký và khóa tiền cọc trước khi đặt giá");
        }

        Optional<Bid> previousTopBid = bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(auctionId, "VALID");
        BigDecimal minRequired = previousTopBid
            .map(b -> b.getBidAmount().add(auction.getBidIncrement()))
            .orElse(auction.getStartingPrice());

        if (payload == null || payload.getBidAmount() == null || payload.getBidAmount().compareTo(minRequired) < 0) {
            return sendBidError(username, auctionId, "INVALID_BID_AMOUNT", "Giá đặt phải lớn hơn hoặc bằng " + minRequired);
        }

        boolean isSameTopBidder = previousTopBid.isPresent() && bidder.getId().equals(previousTopBid.orElseThrow().getBidderId());
        BigDecimal amountToDeduct = isSameTopBidder
            ? payload.getBidAmount().subtract(previousTopBid.orElseThrow().getBidAmount())
            : payload.getBidAmount();

        Wallet bidderWallet = walletRepository.findByUserIdForUpdate(bidder.getId()).orElse(null);
        if (bidderWallet == null || bidderWallet.getCoinBalance().compareTo(amountToDeduct) < 0) {
            return sendBidError(username, auctionId, "INSUFFICIENT_BALANCE", "Số dư khả dụng trong ví không đủ để đặt giá mức này");
        }

        bidderWallet.setCoinBalance(bidderWallet.getCoinBalance().subtract(amountToDeduct));
        walletRepository.save(bidderWallet);

        WalletTransaction holdTx = new WalletTransaction();
        holdTx.setWalletId(bidderWallet.getId());
        holdTx.setDepositId(deposit.orElseThrow().getId());
        holdTx.setTransactionType("BID_HOLD");
        holdTx.setAmount(amountToDeduct);
        holdTx.setStatus("SUCCESS");
        holdTx.setCreatedAt(now);
        walletTransactionRepository.save(holdTx);

        if (previousTopBid.isPresent() && !isSameTopBidder) {
            Long prevBidderId = previousTopBid.orElseThrow().getBidderId();
            BigDecimal prevAmount = previousTopBid.orElseThrow().getBidAmount();
            walletRepository.findByUserIdForUpdate(prevBidderId).ifPresent(prevWallet -> {
                prevWallet.setCoinBalance(prevWallet.getCoinBalance().add(prevAmount));
                walletRepository.save(prevWallet);

                WalletTransaction refundTx = new WalletTransaction();
                refundTx.setWalletId(prevWallet.getId());
                refundTx.setTransactionType("BID_REFUND");
                refundTx.setAmount(prevAmount);
                refundTx.setStatus("SUCCESS");
                refundTx.setCreatedAt(now);
                walletTransactionRepository.save(refundTx);
            });
        }

        Bid bid = new Bid();
        bid.setAuctionId(auctionId);
        bid.setBidderId(bidder.getId());
        bid.setBidAmount(payload.getBidAmount());
        bid.setPlacedAt(now);
        bid.setValidityStatus("VALID");
        bid = bidRepository.save(bid);

        if (auction.getEndAt() != null && Duration.between(now, auction.getEndAt()).getSeconds() <= AUTO_EXTEND_WINDOW_SECONDS) {
            Instant newEndAt = now.plusSeconds(AUTO_EXTEND_WINDOW_SECONDS);
            auction.setEndAt(newEndAt);
            auctionRepository.save(auction);

            Map<String, Object> extendedEvent = new LinkedHashMap<>();
            extendedEvent.put("event", "AUCTION_EXTENDED");
            extendedEvent.put("auctionId", auctionId);
            extendedEvent.put("newEndAt", newEndAt.toString());
            extendedEvent.put("reason", "Đặt giá sát giờ kết thúc");
            sendAfterCommit(() -> messagingTemplate.convertAndSend("/topic/auction/" + auctionId, (Object) extendedEvent));
        }

        Map<String, Object> newBidEvent = new LinkedHashMap<>();
        newBidEvent.put("event", "NEW_BID");
        newBidEvent.put("bidId", bid.getId());
        newBidEvent.put("auctionId", auctionId);
        newBidEvent.put("currentPrice", bid.getBidAmount());
        // Topic công khai: chỉ phát bí danh, không lộ id thật của người dẫn đầu.
        newBidEvent.put("highestBidderAlias", SellerAuctionService.formatBidderAlias(bidder.getId()));
        newBidEvent.put("placedAt", bid.getPlacedAt().toString());
        sendAfterCommit(() -> messagingTemplate.convertAndSend("/topic/auction/" + auctionId, (Object) newBidEvent));

        if (previousTopBid.isPresent() && !bidder.getId().equals(previousTopBid.orElseThrow().getBidderId())) {
            notifyOutbidUser(previousTopBid.orElseThrow().getBidderId(), auctionId, bid.getBidAmount());
        }
        return BidMetrics.ACCEPTED;
    }

    private void notifyOutbidUser(Long previousBidderId, Long auctionId, BigDecimal newPrice) {
        Notification notification = new Notification();
        notification.setRecipientId(previousBidderId);
        notification.setNotificationType("OUTBID");
        notification.setContent("Bạn đã bị vượt giá tại phiên đấu giá #" + auctionId + " (giá mới: " + newPrice + ")");
        notification.setIsRead(Boolean.FALSE);
        Notification savedNotification = notificationRepository.save(notification);

        long unreadCount = notificationRepository.countByRecipientIdAndIsReadFalse(previousBidderId);
        userRepository.findById(previousBidderId).ifPresent(prevUser -> {
            Map<String, Object> wsPayload = new LinkedHashMap<>();
            wsPayload.put("event", "NOTIFICATION");
            wsPayload.put("notificationId", savedNotification.getId());
            wsPayload.put("notificationType", "OUTBID");
            wsPayload.put("content", savedNotification.getContent());
            wsPayload.put("unreadCount", unreadCount);
            sendAfterCommit(() -> messagingTemplate.convertAndSendToUser(prevUser.getLogin(), "/queue/notifications", wsPayload));
        });
    }

    private void sendAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        action.run();
                    }
                }
            );
        } else {
            action.run();
        }
    }

    private String sendBidError(String username, Long auctionId, String errorCode, String message) {
        Map<String, Object> errorEvent = new LinkedHashMap<>();
        errorEvent.put("event", "BID_ERROR");
        errorEvent.put("auctionId", auctionId);
        errorEvent.put("errorCode", errorCode);
        errorEvent.put("message", message);
        messagingTemplate.convertAndSendToUser(username, "/queue/errors", errorEvent);
        return errorCode;
    }

    private Map<String, Object> toBidItem(Bid bid, boolean includeAuctionId) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("bidId", bid.getId());
        if (includeAuctionId) {
            item.put("auctionId", bid.getAuctionId());
        }
        item.put("bidAmount", bid.getBidAmount());
        item.put("placedAt", bid.getPlacedAt());
        item.put("validityStatus", bid.getValidityStatus());
        return item;
    }

    private Auction findAuctionOrThrow(Long auctionId) {
        return auctionRepository
            .findById(auctionId)
            .orElseThrow(() -> new BadRequestServiceException("Phiên đấu giá không tồn tại", ENTITY_NAME, "auctionnotfound"));
    }

    private void validateNotSeller(Auction auction, Long bidderId) {
        productRepository
            .findById(auction.getProductId())
            .filter(p -> bidderId.equals(p.getSellerId()))
            .ifPresent(p -> {
                throw new BadRequestServiceException(
                    "Không thể tham gia phiên đấu giá từ sản phẩm của bạn",
                    ENTITY_NAME,
                    "sellercannotbid"
                );
            });
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() ->
            new BadRequestServiceException("Chưa đăng nhập", ENTITY_NAME, "unauthorized")
        );
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản không tồn tại", ENTITY_NAME, "usernotfound"));
    }
}
