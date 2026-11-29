package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.MyRefundItemDTO;
import com.auction.system.service.dto.PageResponseDTO;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class UserRefundService {

    private static final String ENTITY_NAME = "refund";

    private final RefundRepository refundRepository;
    private final PaymentRepository paymentRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final UserRepository userRepository;

    public UserRefundService(
        RefundRepository refundRepository,
        PaymentRepository paymentRepository,
        AuctionOrderRepository auctionOrderRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        UserRepository userRepository
    ) {
        this.refundRepository = refundRepository;
        this.paymentRepository = paymentRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.userRepository = userRepository;
    }

    public PageResponseDTO<MyRefundItemDTO> listMyRefunds(int page, int size) {
        User currentUser = getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);

        Page<Refund> refundPage = refundRepository.findByParticipantUserId(currentUser.getId(), PageRequest.of(safePage, safeSize));
        List<Refund> refunds = refundPage.getContent();
        if (refunds.isEmpty()) {
            return new PageResponseDTO<>(List.of(), refundPage.getTotalElements(), safePage, safeSize);
        }

        Set<Long> paymentIds = refunds.stream().map(Refund::getPaymentId).collect(Collectors.toSet());
        Map<Long, Payment> paymentById = paymentRepository
            .findAllById(paymentIds)
            .stream()
            .collect(Collectors.toMap(Payment::getId, Function.identity()));

        Set<Long> orderIds = paymentById.values().stream().map(Payment::getOrderId).collect(Collectors.toSet());
        Map<Long, AuctionOrder> orderById = auctionOrderRepository
            .findAllById(orderIds)
            .stream()
            .collect(Collectors.toMap(AuctionOrder::getId, Function.identity()));

        Set<Long> auctionIds = orderById.values().stream().map(AuctionOrder::getAuctionId).collect(Collectors.toSet());
        Map<Long, Auction> auctionById = auctionRepository
            .findAllById(auctionIds)
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));

        Set<Long> productIds = auctionById.values().stream().map(Auction::getProductId).collect(Collectors.toSet());
        Map<Long, Product> productById = productRepository
            .findAllById(productIds)
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));

        List<MyRefundItemDTO> items = refunds
            .stream()
            .map(refund -> {
                Payment payment = paymentById.get(refund.getPaymentId());
                AuctionOrder order = payment != null ? orderById.get(payment.getOrderId()) : null;
                Auction auction = order != null ? auctionById.get(order.getAuctionId()) : null;
                Product product = auction != null ? productById.get(auction.getProductId()) : null;
                return toDTO(refund, payment, order, product);
            })
            .toList();

        return new PageResponseDTO<>(items, refundPage.getTotalElements(), safePage, safeSize);
    }

    public MyRefundItemDTO getMyRefund(Long refundId) {
        User currentUser = getCurrentUser();
        Refund refund = refundRepository
            .findById(refundId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu hoàn tiền"));

        Payment payment = paymentRepository
            .findById(refund.getPaymentId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy thanh toán liên quan đến hoàn tiền"));

        AuctionOrder order = auctionOrderRepository
            .findById(payment.getOrderId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng liên quan đến hoàn tiền"));

        Auction auction = auctionRepository
            .findById(order.getAuctionId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá của đơn hàng"));

        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của đơn hàng"));

        Long buyerId = resolveBuyerId(order.getAuctionId());
        Long sellerId = product.getSellerId();
        Long userId = currentUser.getId();

        if (!userId.equals(sellerId) && !userId.equals(buyerId)) {
            throw new AccessDeniedException("Bạn không có quyền xem thông tin hoàn tiền này");
        }

        return toDTO(refund, payment, order, product);
    }

    private Long resolveBuyerId(Long auctionId) {
        return auctionResultRepository
            .findById(auctionId)
            .map(AuctionResult::getWinningBidId)
            .flatMap(bidRepository::findById)
            .map(Bid::getBidderId)
            .orElse(null);
    }

    private MyRefundItemDTO toDTO(Refund refund, Payment payment, AuctionOrder order, Product product) {
        MyRefundItemDTO dto = new MyRefundItemDTO();
        dto.setRefundId(refund.getId());
        dto.setPaymentId(refund.getPaymentId());
        dto.setOrderId(order != null ? order.getId() : payment != null ? payment.getOrderId() : null);
        dto.setAuctionId(order != null ? order.getAuctionId() : null);
        dto.setProductInformation(product != null ? product.getProductInformation() : null);
        dto.setRequestedAmount(refund.getAmount());
        dto.setApprovedAmount(null);
        dto.setRefundedAmount(null);
        dto.setStatus(null);
        dto.setReason(null);
        dto.setCreatedAt(refund.getCreatedAt());
        return dto;
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản người dùng không tồn tại", ENTITY_NAME, "usernotfound"));
    }
}
