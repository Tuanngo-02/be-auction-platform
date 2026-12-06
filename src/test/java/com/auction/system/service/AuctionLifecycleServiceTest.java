package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class AuctionLifecycleServiceTest {

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private BidRepository bidRepository;

    @Mock
    private AuctionResultRepository auctionResultRepository;

    @Mock
    private AuctionOrderRepository auctionOrderRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private WalletRepository walletRepository;

    @Mock
    private WalletTransactionRepository walletTransactionRepository;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @Mock
    private RLock rLock;

    private AuctionLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        TransactionTemplate transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };

        lifecycleService = new AuctionLifecycleService(
            auctionRepository,
            bidRepository,
            auctionResultRepository,
            auctionOrderRepository,
            productRepository,
            walletRepository,
            walletTransactionRepository,
            notificationRepository,
            userRepository,
            notificationService,
            redissonClient,
            messagingTemplate,
            transactionTemplate
        );
    }

    @Test
    void activateScheduledAuctions_transitionsToActiveWhenStartAtReached() {
        Instant now = Instant.now();
        Auction scheduled = new Auction();
        scheduled.setId(10L);
        scheduled.setStatus("SCHEDULED");
        scheduled.setStartAt(now.minusSeconds(5));
        scheduled.setEndAt(now.plusSeconds(3600));

        when(auctionRepository.findByStatusAndStartAtLessThanEqual("SCHEDULED", now)).thenReturn(List.of(scheduled));
        when(auctionRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(scheduled));

        int count = lifecycleService.activateScheduledAuctions(now);

        assertThat(count).isEqualTo(1);
        assertThat(scheduled.getStatus()).isEqualTo("ACTIVE");
        verify(auctionRepository).save(scheduled);
    }

    @Test
    void closeExpiredAuctions_withValidWinner_createsResultOrderNotificationsAndBroadcastsEnded() throws Exception {
        Instant now = Instant.now();
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(20L);
        auction.setStatus("ACTIVE");
        auction.setStartingPrice(new BigDecimal("1000000"));
        auction.setReservePrice(new BigDecimal("5000000"));
        auction.setEndAt(now.minusSeconds(2));

        Bid winningBid = new Bid();
        winningBid.setId(999L);
        winningBid.setAuctionId(1L);
        winningBid.setBidderId(101L);
        winningBid.setBidAmount(new BigDecimal("8500000"));
        winningBid.setValidityStatus("VALID");

        Product product = new Product();
        product.setId(20L);
        product.setSellerId(202L);

        User winner = new User();
        winner.setId(101L);
        winner.setLogin("bidder101");

        User seller = new User();
        seller.setId(202L);
        seller.setLogin("seller202");

        Notification winnerNotif = new Notification();
        winnerNotif.setId(501L);
        winnerNotif.setNotificationType("AUCTION_WON");
        winnerNotif.setContent("Chúc mừng!");

        Notification sellerNotif = new Notification();
        sellerNotif.setId(502L);
        sellerNotif.setNotificationType("AUCTION_ENDED");
        sellerNotif.setContent("Đã kết thúc");

        when(auctionRepository.findByStatusAndEndAtLessThanEqual("ACTIVE", now)).thenReturn(List.of(auction));
        when(redissonClient.getLock("lock:auction:1")).thenReturn(rLock);
        when(rLock.tryLock(2, 10, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(auctionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(auction));
        when(bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(1L, "VALID")).thenReturn(
            Optional.of(winningBid)
        );
        when(auctionResultRepository.existsById(1L)).thenReturn(false);
        when(auctionOrderRepository.existsByAuctionId(1L)).thenReturn(false);
        when(productRepository.findById(20L)).thenReturn(Optional.of(product));
        when(notificationService.notify(eq(101L), eq("AUCTION_WON"), anyString())).thenReturn(winnerNotif);
        when(notificationService.notify(eq(202L), eq("AUCTION_ENDED"), anyString())).thenReturn(sellerNotif);
        when(notificationRepository.countByRecipientIdAndIsReadFalse(101L)).thenReturn(1L);
        when(notificationRepository.countByRecipientIdAndIsReadFalse(202L)).thenReturn(2L);
        when(userRepository.findById(101L)).thenReturn(Optional.of(winner));
        when(userRepository.findById(202L)).thenReturn(Optional.of(seller));

        int closed = lifecycleService.closeExpiredAuctions(now);

        assertThat(closed).isEqualTo(1);
        assertThat(auction.getStatus()).isEqualTo("FINISHED");

        ArgumentCaptor<AuctionResult> resultCaptor = ArgumentCaptor.forClass(AuctionResult.class);
        verify(auctionResultRepository).save(resultCaptor.capture());
        assertThat(resultCaptor.getValue().getAuctionId()).isEqualTo(1L);
        assertThat(resultCaptor.getValue().getWinningBidId()).isEqualTo(999L);

        ArgumentCaptor<AuctionOrder> orderCaptor = ArgumentCaptor.forClass(AuctionOrder.class);
        verify(auctionOrderRepository).save(orderCaptor.capture());
        assertThat(orderCaptor.getValue().getAuctionId()).isEqualTo(1L);
        assertThat(orderCaptor.getValue().getOrderStatus()).isEqualTo("UNPAID");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> wsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/auction/1"), (Object) wsCaptor.capture());
        assertThat(wsCaptor.getValue())
            .containsEntry("event", "AUCTION_ENDED")
            .containsEntry("auctionId", 1L)
            .containsEntry("status", "FINISHED")
            .containsEntry("winningBidId", 999L)
            .containsEntry("winningPrice", new BigDecimal("8500000"))
            .containsEntry("winnerId", 101L);

        verify(messagingTemplate).convertAndSendToUser(eq("bidder101"), eq("/queue/notifications"), any());
        verify(messagingTemplate).convertAndSendToUser(eq("seller202"), eq("/queue/notifications"), any());
    }

    @Test
    void closeExpiredAuctions_belowReservePrice_refundsTopBidAndBroadcastsNullWinner() throws Exception {
        Instant now = Instant.now();
        Auction auction = new Auction();
        auction.setId(2L);
        auction.setProductId(30L);
        auction.setStatus("ACTIVE");
        auction.setStartingPrice(new BigDecimal("1000000"));
        auction.setReservePrice(new BigDecimal("5000000"));
        auction.setEndAt(now.minusSeconds(2));

        Bid lowBid = new Bid();
        lowBid.setId(888L);
        lowBid.setAuctionId(2L);
        lowBid.setBidderId(105L);
        lowBid.setBidAmount(new BigDecimal("3000000"));
        lowBid.setValidityStatus("VALID");

        Wallet wallet = new Wallet();
        wallet.setId(77L);
        wallet.setUserId(105L);
        wallet.setCoinBalance(new BigDecimal("1000000"));

        when(auctionRepository.findByStatusAndEndAtLessThanEqual("ACTIVE", now)).thenReturn(List.of(auction));
        when(redissonClient.getLock("lock:auction:2")).thenReturn(rLock);
        when(rLock.tryLock(2, 10, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(auctionRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(auction));
        when(bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(2L, "VALID")).thenReturn(Optional.of(lowBid));
        when(walletRepository.findByUserIdForUpdate(105L)).thenReturn(Optional.of(wallet));
        when(auctionResultRepository.existsById(2L)).thenReturn(false);
        when(productRepository.findById(30L)).thenReturn(Optional.empty());

        int closed = lifecycleService.closeExpiredAuctions(now);

        assertThat(closed).isEqualTo(1);
        assertThat(auction.getStatus()).isEqualTo("FINISHED");
        assertThat(wallet.getCoinBalance()).isEqualByComparingTo("4000000");

        verify(auctionOrderRepository, never()).save(any());

        ArgumentCaptor<AuctionResult> resultCaptor = ArgumentCaptor.forClass(AuctionResult.class);
        verify(auctionResultRepository).save(resultCaptor.capture());
        assertThat(resultCaptor.getValue().getWinningBidId()).isNull();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> wsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/auction/2"), (Object) wsCaptor.capture());
        assertThat(wsCaptor.getValue())
            .containsEntry("event", "AUCTION_ENDED")
            .containsEntry("status", "FINISHED")
            .containsEntry("winningBidId", null)
            .containsEntry("winningPrice", null)
            .containsEntry("winnerId", null);
    }

    @Test
    void closeExpiredAuctions_oneAuctionFails_othersStillClosedAndNotifyFailureDoesNotUndoClose() throws Exception {
        Instant now = Instant.now();
        Auction broken = new Auction();
        broken.setId(3L);
        broken.setStatus("ACTIVE");
        broken.setEndAt(now.minusSeconds(1));

        Auction ok = new Auction();
        ok.setId(4L);
        ok.setProductId(40L);
        ok.setStatus("ACTIVE");
        ok.setEndAt(now.minusSeconds(1));

        Bid bid = new Bid();
        bid.setId(77L);
        bid.setAuctionId(4L);
        bid.setBidderId(101L);
        bid.setBidAmount(new BigDecimal("2000000"));
        bid.setValidityStatus("VALID");

        when(auctionRepository.findByStatusAndEndAtLessThanEqual("ACTIVE", now)).thenReturn(List.of(broken, ok));
        when(redissonClient.getLock(anyString())).thenReturn(rLock);
        when(rLock.tryLock(2, 10, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(auctionRepository.findByIdForUpdate(3L)).thenThrow(new IllegalStateException("DB error"));
        when(auctionRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(ok));
        when(bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(4L, "VALID")).thenReturn(Optional.of(bid));
        when(auctionResultRepository.existsById(4L)).thenReturn(false);
        when(auctionOrderRepository.existsByAuctionId(4L)).thenReturn(false);
        when(productRepository.findById(40L)).thenReturn(Optional.empty());
        when(notificationService.notify(eq(101L), eq("AUCTION_WON"), anyString())).thenThrow(new IllegalStateException("notify failed"));

        int closed = lifecycleService.closeExpiredAuctions(now);

        assertThat(closed).isEqualTo(1);
        assertThat(ok.getStatus()).isEqualTo("FINISHED");
        verify(auctionOrderRepository).save(any(AuctionOrder.class));
        verify(messagingTemplate).convertAndSend(eq("/topic/auction/4"), any(Object.class));
        verify(rLock, times(2)).unlock();
    }

    @Test
    void processAuctionLifecycle_activationFailure_doesNotSkipClosing() {
        when(auctionRepository.findByStatusAndStartAtLessThanEqual(eq("SCHEDULED"), any())).thenThrow(new IllegalStateException("boom"));
        when(auctionRepository.findByStatusAndEndAtLessThanEqual(eq("ACTIVE"), any())).thenReturn(List.of());

        lifecycleService.processAuctionLifecycle();

        verify(auctionRepository).findByStatusAndEndAtLessThanEqual(eq("ACTIVE"), any());
    }
}
