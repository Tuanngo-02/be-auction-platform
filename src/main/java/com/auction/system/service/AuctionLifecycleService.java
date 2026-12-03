package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Quản lý vòng đời tự động của phiên đấu giá:
 * <ul>
 *   <li>Chuyển {@code SCHEDULED -> ACTIVE} khi tới {@code start_at}.</li>
 *   <li>Chốt phiên {@code ACTIVE -> FINISHED} khi tới {@code end_at}, tạo {@link AuctionResult},
 *   {@link AuctionOrder} (nếu có người thắng hợp lệ), gửi thông báo và phát sự kiện
 *   {@code WS_BROADCAST_ENDED} lên {@code /topic/auction/{auctionId}}.</li>
 * </ul>
 */
@Service
public class AuctionLifecycleService {

    private static final Logger LOG = LoggerFactory.getLogger(AuctionLifecycleService.class);
    private static final String STATUS_SCHEDULED = "SCHEDULED";
    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_FINISHED = "FINISHED";

    private final AuctionRepository auctionRepository;
    private final BidRepository bidRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final ProductRepository productRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final RedissonClient redissonClient;
    private final SimpMessagingTemplate messagingTemplate;
    private final TransactionTemplate transactionTemplate;

    public AuctionLifecycleService(
        AuctionRepository auctionRepository,
        BidRepository bidRepository,
        AuctionResultRepository auctionResultRepository,
        AuctionOrderRepository auctionOrderRepository,
        ProductRepository productRepository,
        WalletRepository walletRepository,
        WalletTransactionRepository walletTransactionRepository,
        NotificationRepository notificationRepository,
        UserRepository userRepository,
        NotificationService notificationService,
        RedissonClient redissonClient,
        SimpMessagingTemplate messagingTemplate,
        TransactionTemplate transactionTemplate
    ) {
        this.auctionRepository = auctionRepository;
        this.bidRepository = bidRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.productRepository = productRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.redissonClient = redissonClient;
        this.messagingTemplate = messagingTemplate;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(fixedDelayString = "${application.auction.lifecycle-interval-ms:5000}", initialDelay = 5000)
    public void processAuctionLifecycle() {
        Instant now = Instant.now();
        activateScheduledAuctions(now);
        closeExpiredAuctions(now);
    }

    public int activateScheduledAuctions(Instant now) {
        List<Auction> toActivate = auctionRepository.findByStatusAndStartAtLessThanEqual(STATUS_SCHEDULED, now);
        if (toActivate.isEmpty()) {
            return 0;
        }
        int activated = 0;
        for (Auction auction : toActivate) {
            Boolean updated = transactionTemplate.execute(status -> {
                Auction fresh = auctionRepository.findById(auction.getId()).orElse(null);
                if (fresh == null || !STATUS_SCHEDULED.equalsIgnoreCase(fresh.getStatus())) {
                    return Boolean.FALSE;
                }
                if (fresh.getStartAt() != null && fresh.getStartAt().isAfter(now)) {
                    return Boolean.FALSE;
                }
                fresh.setStatus(STATUS_ACTIVE);
                auctionRepository.save(fresh);
                return Boolean.TRUE;
            });
            if (Boolean.TRUE.equals(updated)) {
                activated++;
            }
        }
        if (activated > 0) {
            LOG.info("Activated {} scheduled auctions", activated);
        }
        return activated;
    }

    public int closeExpiredAuctions(Instant now) {
        List<Auction> expired = auctionRepository.findByStatusAndEndAtLessThanEqual(STATUS_ACTIVE, now);
        if (expired.isEmpty()) {
            return 0;
        }
        int closed = 0;
        for (Auction auction : expired) {
            if (closeAuctionWithLock(auction.getId(), now)) {
                closed++;
            }
        }
        if (closed > 0) {
            LOG.info("Closed {} expired auctions", closed);
        }
        return closed;
    }

    public boolean closeAuctionWithLock(Long auctionId, Instant now) {
        RLock lock = redissonClient.getLock("lock:auction:" + auctionId);
        boolean locked = false;
        try {
            locked = lock.tryLock(2, 10, TimeUnit.SECONDS);
            if (!locked) {
                LOG.warn("Could not acquire lock to close auction {}", auctionId);
                return false;
            }
            CloseOutcome outcome = transactionTemplate.execute(status -> closeAuctionInTx(auctionId, now));
            if (outcome == null) {
                return false;
            }
            messagingTemplate.convertAndSend("/topic/auction/" + auctionId, (Object) outcome.endedPayload());
            for (UserWsNotification notif : outcome.userNotifications()) {
                messagingTemplate.convertAndSendToUser(notif.login(), "/queue/notifications", notif.payload());
            }
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while closing auction {}", auctionId, ex);
            return false;
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private CloseOutcome closeAuctionInTx(Long auctionId, Instant now) {
        Auction auction = auctionRepository.findById(auctionId).orElse(null);
        if (auction == null || !STATUS_ACTIVE.equalsIgnoreCase(auction.getStatus())) {
            return null;
        }
        if (auction.getEndAt() != null && auction.getEndAt().isAfter(now)) {
            return null;
        }

        Optional<Bid> topBidOpt = bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(auctionId, "VALID");
        boolean meetsReserve =
            topBidOpt.isPresent() &&
            (auction.getReservePrice() == null || topBidOpt.get().getBidAmount().compareTo(auction.getReservePrice()) >= 0);

        Bid winningBid = meetsReserve ? topBidOpt.get() : null;
        if (topBidOpt.isPresent() && !meetsReserve) {
            refundUnmetReserveTopBid(topBidOpt.get(), now);
        }

        auction.setStatus(STATUS_FINISHED);
        auctionRepository.save(auction);

        Long winningBidId = winningBid != null ? winningBid.getId() : null;
        BigDecimal winningPrice = winningBid != null ? winningBid.getBidAmount() : null;
        Long winnerId = winningBid != null ? winningBid.getBidderId() : null;

        if (!auctionResultRepository.existsById(auctionId)) {
            AuctionResult result = new AuctionResult();
            result.setAuctionId(auctionId);
            result.setWinningBidId(winningBidId);
            auctionResultRepository.save(result);
        }

        if (winningBid != null && !auctionOrderRepository.existsByAuctionId(auctionId)) {
            AuctionOrder order = new AuctionOrder();
            order.setAuctionId(auctionId);
            order.setOrderStatus("UNPAID");
            order.setCreatedAt(now);
            auctionOrderRepository.save(order);
        }

        List<UserWsNotification> userNotifications = new ArrayList<>();
        if (winnerId != null) {
            String winMsg =
                "Chúc mừng! Bạn đã thắng phiên đấu giá #AUC-" +
                auctionId +
                " với mức giá " +
                winningPrice +
                " VNĐ. Vui lòng hoàn tất thanh toán đơn hàng.";
            createAndQueueUserNotification(winnerId, "AUCTION_WON", winMsg, userNotifications);
        }

        productRepository
            .findById(auction.getProductId())
            .map(Product::getSellerId)
            .ifPresent(sellerId -> {
                String sellerMsg = winnerId != null
                    ? "Phiên đấu giá #AUC-" + auctionId + " đã kết thúc với giá trúng " + winningPrice + " VNĐ."
                    : "Phiên đấu giá #AUC-" + auctionId + " đã kết thúc nhưng không có lượt trả giá đạt điều kiện.";
                createAndQueueUserNotification(sellerId, "AUCTION_ENDED", sellerMsg, userNotifications);
            });

        Map<String, Object> endedPayload = new LinkedHashMap<>();
        endedPayload.put("event", "AUCTION_ENDED");
        endedPayload.put("auctionId", auctionId);
        endedPayload.put("status", STATUS_FINISHED);
        endedPayload.put("winningBidId", winningBidId);
        endedPayload.put("winningPrice", winningPrice);
        endedPayload.put("winnerId", winnerId);

        return new CloseOutcome(endedPayload, userNotifications);
    }

    private void refundUnmetReserveTopBid(Bid topBid, Instant now) {
        walletRepository
            .findByUserIdForUpdate(topBid.getBidderId())
            .ifPresent(wallet -> {
                wallet.setCoinBalance(wallet.getCoinBalance().add(topBid.getBidAmount()));
                walletRepository.save(wallet);

                WalletTransaction refundTx = new WalletTransaction();
                refundTx.setWalletId(wallet.getId());
                refundTx.setTransactionType("BID_REFUND");
                refundTx.setAmount(topBid.getBidAmount());
                refundTx.setStatus("SUCCESS");
                refundTx.setCreatedAt(now);
                walletTransactionRepository.save(refundTx);
            });
    }

    private void createAndQueueUserNotification(
        Long recipientId,
        String type,
        String content,
        List<UserWsNotification> sink
    ) {
        try {
            Notification saved = notificationService.notify(recipientId, type, content);
            long unreadCount = notificationRepository.countByRecipientIdAndIsReadFalse(recipientId);
            userRepository
                .findById(recipientId)
                .ifPresent(user -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("event", "NOTIFICATION");
                    payload.put("notificationId", saved.getId());
                    payload.put("notificationType", saved.getNotificationType());
                    payload.put("content", saved.getContent());
                    payload.put("unreadCount", unreadCount);
                    sink.add(new UserWsNotification(user.getLogin(), payload));
                });
        } catch (RuntimeException ex) {
            LOG.warn("Could not notify user {} with type {}: {}", recipientId, type, ex.getMessage());
        }
    }

    private record UserWsNotification(String login, Map<String, Object> payload) {}

    private record CloseOutcome(Map<String, Object> endedPayload, List<UserWsNotification> userNotifications) {}
}
