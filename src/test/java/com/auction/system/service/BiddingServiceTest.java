package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.dto.PlaceBidMessageDTO;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.security.Principal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class BiddingServiceTest {

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private AuctionParticipationRepository participationRepository;

    @Mock
    private DepositRepository depositRepository;

    @Mock
    private BidRepository bidRepository;

    @Mock
    private AuctionResultRepository auctionResultRepository;

    @Mock
    private AuctionOrderRepository auctionOrderRepository;

    @Mock
    private WalletRepository walletRepository;

    @Mock
    private WalletTransactionRepository walletTransactionRepository;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private ProductImageRepository productImageRepository;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @Mock
    private RLock rLock;

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private BiddingService biddingService;

    @BeforeEach
    void setUp() {
        biddingService = new BiddingService(
            auctionRepository,
            productRepository,
            participationRepository,
            depositRepository,
            bidRepository,
            auctionResultRepository,
            auctionOrderRepository,
            walletRepository,
            walletTransactionRepository,
            notificationRepository,
            userRepository,
            paymentRepository,
            productImageRepository,
            redissonClient,
            messagingTemplate,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(PublicAuctionService.class),
            new BidMetrics(meterRegistry)
        );
    }

    @Test
    void placeBidRealtime_validBidNearEnd_savesBidExtendsAuctionAndNotifiesOutbid() throws Exception {
        User bidder = new User();
        bidder.setId(4L);
        bidder.setLogin("bidder@auctionhub.vn");

        User prevBidder = new User();
        prevBidder.setId(5L);
        prevBidder.setLogin("prev@auctionhub.vn");

        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        auction.setStatus("ACTIVE");
        auction.setStartingPrice(new BigDecimal("1000000"));
        auction.setBidIncrement(new BigDecimal("100000"));
        auction.setStartAt(Instant.now().minus(1, ChronoUnit.HOURS));
        auction.setEndAt(Instant.now().plus(30, ChronoUnit.SECONDS));

        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        AuctionParticipation participation = new AuctionParticipation();
        participation.setAuctionId(1L);
        participation.setBidderId(4L);
        participation.setEligibilityStatus("ELIGIBLE");

        Deposit deposit = new Deposit();
        deposit.setId(88L);
        deposit.setAuctionId(1L);
        deposit.setBidderId(4L);
        deposit.setStatus("LOCKED");

        Bid prevBid = new Bid();
        prevBid.setId(100L);
        prevBid.setAuctionId(1L);
        prevBid.setBidderId(5L);
        prevBid.setBidAmount(new BigDecimal("1200000"));

        Notification savedNotification = new Notification();
        savedNotification.setId(301L);
        savedNotification.setRecipientId(5L);
        savedNotification.setContent("Bạn đã bị vượt giá");

        when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(bidder));
        when(redissonClient.getLock("lock:auction:1")).thenReturn(rLock);
        when(rLock.tryLock(5, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(auctionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(participationRepository.findByAuctionIdAndBidderId(1L, 4L)).thenReturn(Optional.of(participation));
        when(depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(1L, 4L)).thenReturn(Optional.of(deposit));
        when(bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(1L, "VALID")).thenReturn(
            Optional.of(prevBid)
        );
        when(bidRepository.save(any(Bid.class))).thenAnswer(inv -> {
            Bid b = inv.getArgument(0);
            b.setId(101L);
            return b;
        });
        when(notificationRepository.save(any(Notification.class))).thenReturn(savedNotification);
        when(notificationRepository.countByRecipientIdAndIsReadFalse(5L)).thenReturn(1L);
        when(userRepository.findById(5L)).thenReturn(Optional.of(prevBidder));

        Wallet bidderWallet = new Wallet();
        bidderWallet.setId(40L);
        bidderWallet.setUserId(4L);
        bidderWallet.setCoinBalance(new BigDecimal("10000000"));
        Wallet prevWallet = new Wallet();
        prevWallet.setId(50L);
        prevWallet.setUserId(5L);
        prevWallet.setCoinBalance(BigDecimal.ZERO);
        when(walletRepository.findByUserIdForUpdate(4L)).thenReturn(Optional.of(bidderWallet));
        when(walletRepository.findByUserIdForUpdate(5L)).thenReturn(Optional.of(prevWallet));

        PlaceBidMessageDTO payload = new PlaceBidMessageDTO();
        payload.setBidAmount(new BigDecimal("1500000"));
        Principal principal = () -> "bidder@auctionhub.vn";

        biddingService.placeBidRealtime(1L, principal, payload);

        verify(auctionRepository).save(auction);
        assertThat(auction.getEndAt()).isAfter(Instant.now().plus(60, ChronoUnit.SECONDS));
        verify(messagingTemplate, times(2)).convertAndSend(eq("/topic/auction/1"), any(Object.class));
        verify(messagingTemplate).convertAndSendToUser(eq("prev@auctionhub.vn"), eq("/queue/notifications"), any(Object.class));
        verify(rLock).unlock();

        // Giữ đủ giá đặt mới từ ví người đặt, hoàn giá cũ cho người bị vượt giá.
        assertThat(bidderWallet.getCoinBalance()).isEqualByComparingTo("8500000");
        assertThat(prevWallet.getCoinBalance()).isEqualByComparingTo("1200000");
        ArgumentCaptor<WalletTransaction> txCaptor = ArgumentCaptor.forClass(WalletTransaction.class);
        verify(walletTransactionRepository, times(2)).save(txCaptor.capture());
        assertThat(txCaptor.getAllValues())
            .extracting(WalletTransaction::getTransactionType, WalletTransaction::getWalletId)
            .containsExactly(tuple("BID_HOLD", 40L), tuple("BID_REFUND", 50L));
        verify(messagingTemplate, never()).convertAndSendToUser(anyString(), eq("/queue/errors"), any(Object.class));
        assertOnlyBidResultRecorded("ACCEPTED");
    }

    @Test
    void placeBidRealtime_unexpectedException_isRecordedAsErrorAndRethrown() throws Exception {
        User bidder = new User();
        bidder.setId(4L);
        when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(bidder));
        when(redissonClient.getLock("lock:auction:1")).thenReturn(rLock);
        when(rLock.tryLock(5, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(auctionRepository.findByIdForUpdate(1L)).thenThrow(new IllegalStateException("db down"));
        Principal principal = () -> "bidder@auctionhub.vn";

        assertThatThrownBy(() -> biddingService.placeBidRealtime(1L, principal, new PlaceBidMessageDTO())).hasMessage("db down");

        verify(rLock).unlock();
        assertOnlyBidResultRecorded("ERROR");
    }

    private void assertOnlyBidResultRecorded(String result) {
        assertThat(meterRegistry.get(BidMetrics.METER_NAME).tag(BidMetrics.RESULT_TAG, result).timer().count()).isEqualTo(1);
        assertThat(meterRegistry.get(BidMetrics.METER_NAME).timers().stream().mapToLong(Timer::count).sum()).isEqualTo(1);
    }

    @Test
    void placeBidRealtime_amountTooLow_sendsBidErrorToUser() throws Exception {
        User bidder = new User();
        bidder.setId(4L);
        bidder.setLogin("bidder@auctionhub.vn");

        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        auction.setStatus("ACTIVE");
        auction.setStartingPrice(new BigDecimal("1000000"));
        auction.setBidIncrement(new BigDecimal("100000"));
        auction.setEndAt(Instant.now().plus(10, ChronoUnit.MINUTES));

        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        AuctionParticipation participation = new AuctionParticipation();
        participation.setEligibilityStatus("ELIGIBLE");
        Deposit deposit = new Deposit();
        deposit.setStatus("LOCKED");

        when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(bidder));
        when(redissonClient.getLock("lock:auction:1")).thenReturn(rLock);
        when(rLock.tryLock(5, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);
        when(auctionRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(participationRepository.findByAuctionIdAndBidderId(1L, 4L)).thenReturn(Optional.of(participation));
        when(depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(1L, 4L)).thenReturn(Optional.of(deposit));
        when(bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(1L, "VALID")).thenReturn(Optional.empty());

        PlaceBidMessageDTO payload = new PlaceBidMessageDTO();
        payload.setBidAmount(new BigDecimal("500000"));
        Principal principal = () -> "bidder@auctionhub.vn";

        biddingService.placeBidRealtime(1L, principal, payload);

        verify(bidRepository, never()).save(any());
        verify(messagingTemplate).convertAndSendToUser(eq("bidder@auctionhub.vn"), eq("/queue/errors"), any(Object.class));
        verify(rLock).unlock();
        assertOnlyBidResultRecorded("INVALID_BID_AMOUNT");
    }

    @Test
    void confirmDeposit_locksWalletBeforeAlreadyDepositedCheckAndRoundsUpLikeDepositService() {
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "bidder@auctionhub.vn",
                "x",
                java.util.List.of()
            )
        );
        try {
            User bidder = new User();
            bidder.setId(4L);
            bidder.setLogin("bidder@auctionhub.vn");

            Auction auction = new Auction();
            auction.setId(1L);
            auction.setProductId(10L);
            auction.setStatus("SCHEDULED");
            // 10% của 1.000.005 = 100.000,5 -> làm tròn LÊN thành 100.001 (cùng công thức AuctionDepositService).
            auction.setStartingPrice(new BigDecimal("1000005"));

            AuctionParticipation participation = new AuctionParticipation();
            participation.setAuctionId(1L);
            participation.setBidderId(4L);
            participation.setEligibilityStatus("PENDING_DEPOSIT");

            Wallet wallet = new Wallet();
            wallet.setId(40L);
            wallet.setUserId(4L);
            wallet.setCoinBalance(new BigDecimal("500000"));

            when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(bidder));
            when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
            when(productRepository.findById(10L)).thenReturn(Optional.empty());
            when(participationRepository.findByAuctionIdAndBidderId(1L, 4L)).thenReturn(Optional.of(participation));
            when(walletRepository.findByUserIdForUpdate(4L)).thenReturn(Optional.of(wallet));
            when(depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(1L, 4L)).thenReturn(Optional.empty());
            when(depositRepository.save(any(Deposit.class))).thenAnswer(inv -> inv.getArgument(0));

            biddingService.confirmDeposit(1L, null);

            org.mockito.InOrder inOrder = inOrder(walletRepository, depositRepository);
            inOrder.verify(walletRepository).findByUserIdForUpdate(4L);
            inOrder.verify(depositRepository).findTopByAuctionIdAndBidderIdOrderByIdDesc(1L, 4L);
            assertThat(wallet.getCoinBalance()).isEqualByComparingTo("399999");
            assertThat(participation.getEligibilityStatus()).isEqualTo("ELIGIBLE");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
