package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.dto.PayWinningAuctionRequestDTO;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class OrderPaymentServiceTest {

    @Mock
    private AuctionOrderRepository orderRepository;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private AuctionResultRepository auctionResultRepository;

    @Mock
    private BidRepository bidRepository;

    @Mock
    private DepositRepository depositRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private WalletRepository walletRepository;

    @Mock
    private WalletTransactionRepository walletTransactionRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductImageRepository productImageRepository;

    @Mock
    private AddressRepository addressRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private OtpVerificationRepository otpVerificationRepository;

    @Mock
    private MailService mailService;

    @Mock
    private ShipmentRepository shipmentRepository;

    private OrderPaymentService orderPaymentService;

    @BeforeEach
    void setUp() {
        orderPaymentService = new OrderPaymentService(
            orderRepository,
            auctionRepository,
            auctionResultRepository,
            bidRepository,
            depositRepository,
            paymentRepository,
            walletRepository,
            walletTransactionRepository,
            productRepository,
            productImageRepository,
            addressRepository,
            userRepository,
            otpVerificationRepository,
            mailService,
            shipmentRepository,
            List.of(),
            "",
            mock(OtpAttemptGuard.class),
            mock(Environment.class)
        );
        User winner = new User();
        winner.setId(4L);
        winner.setLogin("bidder@auctionhub.vn");
        winner.setEmail("bidder@auctionhub.vn");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("bidder@auctionhub.vn", "pw"));
        lenient().when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(winner));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void payWinningAuction_shouldDeductWinningMinusDepositAndSetWaitingDelivery() {
        AuctionOrder order = new AuctionOrder();
        order.setId(45L);
        order.setAuctionId(2L);
        order.setOrderStatus("PENDING_PAYMENT");

        Auction auction = new Auction();
        auction.setId(2L);
        auction.setProductId(20L);

        AuctionResult result = new AuctionResult();
        result.setAuctionId(2L);
        result.setWinningBidId(100L);

        Bid winBid = new Bid();
        winBid.setId(100L);
        winBid.setBidderId(4L);
        winBid.setBidAmount(new BigDecimal("15000000"));

        Deposit deposit = new Deposit();
        deposit.setId(5L);
        deposit.setAmount(new BigDecimal("1000000"));
        deposit.setStatus("LOCKED");

        Wallet wallet = new Wallet();
        wallet.setId(4L);
        wallet.setUserId(4L);
        wallet.setCoinBalance(new BigDecimal("20000000"));

        OtpVerification otp = new OtpVerification();
        otp.setEmail("bidder@auctionhub.vn");
        otp.setOtpCode("123456");
        otp.setOtpType("ORDER_PAYMENT_45");
        otp.setExpiresAt(Instant.now().plusSeconds(300));
        otp.setUsed(false);

        when(orderRepository.findByIdForUpdate(45L)).thenReturn(Optional.of(order));
        when(auctionRepository.findById(2L)).thenReturn(Optional.of(auction));
        when(auctionResultRepository.findById(2L)).thenReturn(Optional.of(result));
        when(bidRepository.findById(100L)).thenReturn(Optional.of(winBid));
        when(depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(2L, 4L)).thenReturn(Optional.of(deposit));
        when(paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(45L)).thenReturn(List.of());
        when(
            otpVerificationRepository.findTopByEmailIgnoreCaseAndOtpTypeAndUsedFalseOrderByCreatedAtDesc(
                "bidder@auctionhub.vn",
                "ORDER_PAYMENT_45"
            )
        ).thenReturn(Optional.of(otp));
        when(walletRepository.findByUserIdForUpdate(4L)).thenReturn(Optional.of(wallet));
        when(otpVerificationRepository.markUsedIfUnused(any())).thenReturn(1);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            p.setId(301L);
            return p;
        });

        PayWinningAuctionRequestDTO req = new PayWinningAuctionRequestDTO();
        req.setPaymentMethod("WALLET");
        req.setAmount(new BigDecimal("14000000"));
        req.setOtpCode("123456");

        Map<String, Object> res = orderPaymentService.payWinningAuction(45L, req);

        assertThat(res.get("paymentId")).isEqualTo(301L);
        assertThat(res.get("status")).isEqualTo("PAID");
        assertThat(res.get("orderStatus")).isEqualTo("AWAITTING DELIVERY");
        assertThat(wallet.getCoinBalance()).isEqualByComparingTo("6000000");
        assertThat(deposit.getStatus()).isEqualTo("APPLIED");
    }

    @Test
    void payWinningAuction_shouldFailWhenWalletBalanceInsufficient() {
        AuctionOrder order = new AuctionOrder();
        order.setId(45L);
        order.setAuctionId(2L);
        order.setOrderStatus("PENDING_PAYMENT");

        Auction auction = new Auction();
        auction.setId(2L);
        auction.setProductId(20L);

        AuctionResult result = new AuctionResult();
        result.setAuctionId(2L);
        result.setWinningBidId(100L);

        Bid winBid = new Bid();
        winBid.setId(100L);
        winBid.setBidderId(4L);
        winBid.setBidAmount(new BigDecimal("15000000"));

        Wallet wallet = new Wallet();
        wallet.setId(4L);
        wallet.setUserId(4L);
        wallet.setCoinBalance(new BigDecimal("500000"));

        OtpVerification otp = new OtpVerification();
        otp.setEmail("bidder@auctionhub.vn");
        otp.setOtpCode("123456");
        otp.setOtpType("ORDER_PAYMENT_45");
        otp.setExpiresAt(Instant.now().plusSeconds(300));
        otp.setUsed(false);

        when(orderRepository.findByIdForUpdate(45L)).thenReturn(Optional.of(order));
        when(auctionRepository.findById(2L)).thenReturn(Optional.of(auction));
        when(auctionResultRepository.findById(2L)).thenReturn(Optional.of(result));
        when(bidRepository.findById(100L)).thenReturn(Optional.of(winBid));
        when(depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(2L, 4L)).thenReturn(Optional.empty());
        when(paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(45L)).thenReturn(List.of());
        when(
            otpVerificationRepository.findTopByEmailIgnoreCaseAndOtpTypeAndUsedFalseOrderByCreatedAtDesc(
                "bidder@auctionhub.vn",
                "ORDER_PAYMENT_45"
            )
        ).thenReturn(Optional.of(otp));
        when(walletRepository.findByUserIdForUpdate(4L)).thenReturn(Optional.of(wallet));
        when(otpVerificationRepository.markUsedIfUnused(any())).thenReturn(1);

        PayWinningAuctionRequestDTO req = new PayWinningAuctionRequestDTO();
        req.setPaymentMethod("WALLET");
        req.setOtpCode("123456");

        assertThatThrownBy(() -> orderPaymentService.payWinningAuction(45L, req))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("Số dư ví không đủ");
    }

    private AuctionOrder stubPayableOrder() {
        AuctionOrder order = new AuctionOrder();
        order.setId(45L);
        order.setAuctionId(2L);
        order.setOrderStatus("PENDING_PAYMENT");

        Auction auction = new Auction();
        auction.setId(2L);
        auction.setProductId(20L);

        AuctionResult result = new AuctionResult();
        result.setAuctionId(2L);
        result.setWinningBidId(100L);

        Bid winBid = new Bid();
        winBid.setId(100L);
        winBid.setBidderId(4L);
        winBid.setBidAmount(new BigDecimal("15000000"));

        when(orderRepository.findByIdForUpdate(45L)).thenReturn(Optional.of(order));
        when(auctionRepository.findById(2L)).thenReturn(Optional.of(auction));
        when(auctionResultRepository.findById(2L)).thenReturn(Optional.of(result));
        when(bidRepository.findById(100L)).thenReturn(Optional.of(winBid));
        when(depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(2L, 4L)).thenReturn(Optional.empty());
        when(paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(45L)).thenReturn(List.of());
        return order;
    }

    @Test
    void payWinningAuction_shouldRejectAddressOfAnotherUser() {
        AuctionOrder order = stubPayableOrder();
        Address foreign = new Address();
        foreign.setId(77L);
        foreign.setUserId(99L);
        when(addressRepository.findById(77L)).thenReturn(Optional.of(foreign));

        PayWinningAuctionRequestDTO req = new PayWinningAuctionRequestDTO();
        req.setPaymentMethod("WALLET");
        req.setOtpCode("123456");
        req.setAddressId(77L);

        assertThatThrownBy(() -> orderPaymentService.payWinningAuction(45L, req))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("Địa chỉ giao hàng không hợp lệ");
        assertThat(order.getAddressId()).isNull();
        verify(walletRepository, never()).findByUserIdForUpdate(any());
    }

    @Test
    void payWinningAuction_shouldRejectWhenOtpAlreadyConsumedConcurrently() {
        stubPayableOrder();
        OtpVerification otp = new OtpVerification();
        otp.setId(9L);
        otp.setEmail("bidder@auctionhub.vn");
        otp.setOtpCode("123456");
        otp.setOtpType("ORDER_PAYMENT_45");
        otp.setExpiresAt(Instant.now().plusSeconds(300));
        otp.setUsed(false);
        when(
            otpVerificationRepository.findTopByEmailIgnoreCaseAndOtpTypeAndUsedFalseOrderByCreatedAtDesc(
                "bidder@auctionhub.vn",
                "ORDER_PAYMENT_45"
            )
        ).thenReturn(Optional.of(otp));
        when(otpVerificationRepository.markUsedIfUnused(9L)).thenReturn(0);

        PayWinningAuctionRequestDTO req = new PayWinningAuctionRequestDTO();
        req.setPaymentMethod("WALLET");
        req.setOtpCode("123456");

        assertThatThrownBy(() -> orderPaymentService.payWinningAuction(45L, req)).isInstanceOf(BadRequestServiceException.class);
        verify(walletRepository, never()).findByUserIdForUpdate(any());
        verify(paymentRepository, never()).save(any(Payment.class));
    }
}
