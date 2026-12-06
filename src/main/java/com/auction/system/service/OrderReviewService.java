package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.*;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class OrderReviewService {

    private static final String ENTITY_NAME = "review";
    /** Unique constraint tạo bởi changelog 20261207000004_product_support_integrity.xml. */
    static final String UX_REVIEW_ORDER_REVIEWER = "ux_review_order_reviewer";
    private static final Set<String> REVIEWABLE_ORDER_STATUSES = Set.of("COMPLETED", "DELIVERED");

    private final ReviewRepository reviewRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final UserRepository userRepository;

    public OrderReviewService(
        ReviewRepository reviewRepository,
        AuctionOrderRepository auctionOrderRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        UserRepository userRepository
    ) {
        this.reviewRepository = reviewRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.userRepository = userRepository;
    }

    public OrderMyReviewDTO getMyReview(Long orderId) {
        User currentUser = getCurrentUser();
        OrderParties parties = resolveOrderParties(orderId, currentUser.getId());

        Optional<Review> existingOpt = reviewRepository.findByOrderIdAndReviewerId(orderId, currentUser.getId());
        OrderReviewItemDTO reviewDTO = existingOpt
            .map(r -> new OrderReviewItemDTO(r.getId(), r.getRating(), r.getReviewContent(), r.getCreatedAt()))
            .orElse(null);

        boolean canReview;
        String reason;
        if (existingOpt.isPresent()) {
            canReview = false;
            reason = "Bạn đã đánh giá đơn hàng này rồi";
        } else if (!REVIEWABLE_ORDER_STATUSES.contains(normalizeStatus(parties.order().getOrderStatus()))) {
            canReview = false;
            reason = "Chỉ có thể đánh giá khi đơn hàng ở trạng thái đã giao hoặc hoàn tất";
        } else {
            canReview = true;
            reason = null;
        }

        OrderReviewCounterpartDTO counterpart;
        if (parties.isBuyer()) {
            counterpart = new OrderReviewCounterpartDTO("SELLER", resolveSellerAlias(parties.sellerId()));
        } else {
            counterpart = new OrderReviewCounterpartDTO("BUYER", SellerAuctionService.formatBidderAlias(parties.buyerId()));
        }

        OrderMyReviewDTO dto = new OrderMyReviewDTO();
        dto.setOrderId(orderId);
        dto.setCanReview(canReview);
        dto.setReason(reason);
        dto.setReview(reviewDTO);
        dto.setCounterpart(counterpart);
        return dto;
    }

    @Transactional
    public OrderReviewCreatedDTO createReview(Long orderId, OrderReviewCreateRequestDTO req) {
        if (req == null || req.getRating() == null || req.getRating() < 1 || req.getRating() > 5) {
            throw new BadRequestServiceException("Số sao đánh giá phải từ 1 đến 5", ENTITY_NAME, "invalidrating");
        }
        String content = req.getReviewContent() != null ? req.getReviewContent().trim() : null;
        if (content != null && content.length() > 1000) {
            throw new BadRequestServiceException("Nội dung đánh giá không được vượt quá 1000 ký tự", ENTITY_NAME, "contenttoolong");
        }
        if (StringUtils.isBlank(content)) {
            content = null;
        }

        User currentUser = getCurrentUser();
        OrderParties parties = resolveOrderParties(orderId, currentUser.getId());

        if (!REVIEWABLE_ORDER_STATUSES.contains(normalizeStatus(parties.order().getOrderStatus()))) {
            throw new BadRequestServiceException(
                "Chỉ có thể đánh giá khi đơn hàng ở trạng thái đã giao hoặc hoàn tất",
                ENTITY_NAME,
                "ordernotreviewable"
            );
        }

        if (reviewRepository.existsByOrderIdAndReviewerId(orderId, currentUser.getId())) {
            throw new BadRequestServiceException("Bạn đã đánh giá đơn hàng này rồi", ENTITY_NAME, "alreadyreviewed");
        }

        Review review = new Review();
        review.setOrderId(orderId);
        review.setReviewerId(currentUser.getId());
        review.setRating(req.getRating());
        review.setReviewContent(content);
        review.setCreatedAt(Instant.now());

        Review saved;
        try {
            // id IDENTITY → INSERT chạy ngay khi save; unique (order_id, reviewer_id) chặn race gửi đánh giá trùng
            saved = reviewRepository.save(review);
        } catch (DataIntegrityViolationException ex) {
            if (ConstraintViolationUtils.isViolationOf(ex, UX_REVIEW_ORDER_REVIEWER)) {
                throw new BadRequestServiceException("Bạn đã đánh giá đơn hàng này rồi", ENTITY_NAME, "alreadyreviewed");
            }
            throw ex;
        }
        return new OrderReviewCreatedDTO(saved.getId(), saved.getOrderId(), saved.getRating());
    }

    private OrderParties resolveOrderParties(Long orderId, Long currentUserId) {
        AuctionOrder order = auctionOrderRepository
            .findById(orderId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng"));

        Auction auction = auctionRepository
            .findById(order.getAuctionId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá của đơn hàng"));

        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của đơn hàng"));

        Long sellerId = product.getSellerId();
        Long buyerId = auctionResultRepository
            .findById(auction.getId())
            .map(AuctionResult::getWinningBidId)
            .flatMap(bidRepository::findById)
            .map(Bid::getBidderId)
            .orElse(null);

        boolean isBuyer = currentUserId.equals(buyerId);
        boolean isSeller = currentUserId.equals(sellerId);
        if (!isBuyer && !isSeller) {
            throw new AccessDeniedException("Bạn không phải bên tham gia giao dịch của đơn hàng này");
        }

        return new OrderParties(order, buyerId, sellerId, isBuyer);
    }

    private String resolveSellerAlias(Long sellerId) {
        if (sellerId == null) {
            return "Seller***00";
        }
        return userRepository
            .findById(sellerId)
            .map(User::getFullName)
            .filter(StringUtils::isNotBlank)
            .orElseGet(() -> String.format("Seller***%02d", Math.floorMod(sellerId, 100)));
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản người dùng không tồn tại", ENTITY_NAME, "usernotfound"));
    }

    private String normalizeStatus(String status) {
        return status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
    }

    private record OrderParties(AuctionOrder order, Long buyerId, Long sellerId, boolean isBuyer) {}
}
