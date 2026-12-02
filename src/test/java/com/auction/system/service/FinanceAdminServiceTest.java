package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class FinanceAdminServiceTest {

    @Mock
    private WalletRepository walletRepository;

    @Mock
    private WalletTransactionRepository transactionRepository;

    @Mock
    private WithdrawalRequestRepository withdrawalRepository;

    @Mock
    private DepositRepository depositRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private AuctionOrderRepository orderRepository;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private AuctionResultRepository auctionResultRepository;

    @Mock
    private BidRepository bidRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private RefundRepository refundRepository;

    @Mock
    private FeePolicyRepository feePolicyRepository;

    @Mock
    private AbnormalTransactionAlertRepository abnormalAlertRepository;

    private FinanceAdminService financeAdminService;

    @BeforeEach
    void setUp() {
        financeAdminService = new FinanceAdminService(
            walletRepository,
            transactionRepository,
            withdrawalRepository,
            depositRepository,
            paymentRepository,
            orderRepository,
            auctionRepository,
            auctionResultRepository,
            bidRepository,
            productRepository,
            userRepository,
            refundRepository,
            feePolicyRepository,
            abnormalAlertRepository
        );
        User admin = new User();
        admin.setId(9L);
        admin.setLogin("finance@auctionhub.vn");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("finance@auctionhub.vn", "pw"));
        lenient().when(userRepository.findOneByLogin("finance@auctionhub.vn")).thenReturn(Optional.of(admin));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void processWithdrawalRequest_rejectShouldRefundWalletAndMarkFailed() {
        WithdrawalRequest w = new WithdrawalRequest();
        w.setId(50L);
        w.setWalletId(12L);
        w.setAmount(new BigDecimal("1000000"));
        w.setStatus("PENDING");

        Wallet wallet = new Wallet();
        wallet.setId(12L);
        wallet.setUserId(4L);
        wallet.setCoinBalance(new BigDecimal("2000000"));

        WalletTransaction tx = new WalletTransaction();
        tx.setId(99L);
        tx.setStatus("PENDING");

        when(withdrawalRepository.findById(50L)).thenReturn(Optional.of(w));
        when(walletRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(wallet));
        when(transactionRepository.findByWithdrawalRequestIdOrderByCreatedAtAscIdAsc(50L)).thenReturn(List.of(tx));

        Map<String, Object> res = financeAdminService.processWithdrawalRequest(50L, "REJECT", "Sai số tài khoản");

        assertThat(res.get("status")).isEqualTo("REJECTED");
        assertThat(wallet.getCoinBalance()).isEqualByComparingTo("3000000");
        assertThat(tx.getStatus()).isEqualTo("FAILED");
        verify(transactionRepository, times(2)).save(any(WalletTransaction.class));
    }

    @Test
    void processRefundRequestAdmin_approveShouldCreditWinnerWallet() {
        Refund refund = new Refund();
        refund.setId(12L);
        refund.setPaymentId(301L);
        refund.setAmount(new BigDecimal("8000000"));
        refund.setStatus("PENDING");

        Payment payment = new Payment();
        payment.setId(301L);
        payment.setOrderId(45L);

        AuctionOrder order = new AuctionOrder();
        order.setId(45L);
        order.setAuctionId(2L);
        order.setOrderStatus("AWAITTING DELIVERY");

        AuctionResult result = new AuctionResult();
        result.setAuctionId(2L);
        result.setWinningBidId(100L);

        Bid winBid = new Bid();
        winBid.setId(100L);
        winBid.setBidderId(4L);

        Wallet wallet = new Wallet();
        wallet.setId(4L);
        wallet.setUserId(4L);
        wallet.setCoinBalance(new BigDecimal("1000000"));

        when(refundRepository.findById(12L)).thenReturn(Optional.of(refund));
        when(paymentRepository.findById(301L)).thenReturn(Optional.of(payment));
        when(orderRepository.findById(45L)).thenReturn(Optional.of(order));
        when(auctionResultRepository.findById(2L)).thenReturn(Optional.of(result));
        when(bidRepository.findById(100L)).thenReturn(Optional.of(winBid));
        when(walletRepository.findByUserIdForUpdate(4L)).thenReturn(Optional.of(wallet));
        when(refundRepository.save(any(Refund.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> res = financeAdminService.processRefundRequestAdmin(12L, "APPROVE", "Hủy phiên");

        assertThat(res.get("status")).isEqualTo("APPROVED");
        assertThat(order.getOrderStatus()).isEqualTo("REFUND");
        assertThat(wallet.getCoinBalance()).isEqualByComparingTo("9000000");
        verify(transactionRepository).save(any(WalletTransaction.class));
    }
}
