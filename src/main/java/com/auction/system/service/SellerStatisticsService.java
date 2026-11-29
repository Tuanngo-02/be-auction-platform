package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SellerStatisticsService {

    private static final String ENTITY_NAME = "statistics";
    private static final int MAX_RANGE_DAYS = 366;
    private static final int TOP_PRODUCTS_LIMIT = 5;

    private static final Set<String> FINISHED_AUCTION_STATUSES = Set.of("FINISHED", "ENDED");
    private static final Set<String> PAID_PAYMENT_STATUSES = Set.of("COMPLETED", "SUCCESS", "PAID");

    private final ProductRepository productRepository;
    private final AuctionRepository auctionRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;

    public SellerStatisticsService(
        ProductRepository productRepository,
        AuctionRepository auctionRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        AuctionOrderRepository auctionOrderRepository,
        PaymentRepository paymentRepository,
        UserRepository userRepository
    ) {
        this.productRepository = productRepository;
        this.auctionRepository = auctionRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.paymentRepository = paymentRepository;
        this.userRepository = userRepository;
    }

    public SellerStatisticsDTO getStatistics(String fromDateRaw, String toDateRaw) {
        if (StringUtils.isBlank(fromDateRaw) || StringUtils.isBlank(toDateRaw)) {
            throw new BadRequestServiceException("Tham số fromDate và toDate là bắt buộc", ENTITY_NAME, "missingdaterange");
        }

        LocalDate fromDate = parseIsoDate(fromDateRaw, "fromDate");
        LocalDate toDate = parseIsoDate(toDateRaw, "toDate");

        if (fromDate.isAfter(toDate)) {
            throw new BadRequestServiceException("fromDate phải nhỏ hơn hoặc bằng toDate", ENTITY_NAME, "invaliddaterange");
        }
        long inclusiveDays = ChronoUnit.DAYS.between(fromDate, toDate) + 1;
        if (inclusiveDays > MAX_RANGE_DAYS) {
            throw new BadRequestServiceException("Khoảng thời gian thống kê tối đa là 366 ngày", ENTITY_NAME, "daterangetoolarge");
        }

        User seller = getCurrentUser();
        Long sellerId = seller.getId();

        Instant fromInstant = fromDate.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant toExclusiveInstant = toDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        // 1. Products filtered by product.created_at
        List<Product> productsInRange = productRepository.findBySellerIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            sellerId,
            fromInstant,
            toExclusiveInstant
        );
        long totalProducts = productsInRange.size();
        long approvedProducts = productsInRange
            .stream()
            .filter(p -> "APPROVED".equalsIgnoreCase(p.getApprovalStatus()))
            .count();

        // 2. Auctions filtered by auction.start_at
        List<Auction> auctionsStartedInRange = auctionRepository.findBySellerIdAndStartAtRange(sellerId, fromInstant, toExclusiveInstant);
        long totalAuctions = auctionsStartedInRange.size();
        long activeAuctions = auctionsStartedInRange
            .stream()
            .filter(a -> "ACTIVE".equalsIgnoreCase(a.getStatus()))
            .count();

        Map<String, Long> statusCounts = new HashMap<>();
        for (Auction auction : auctionsStartedInRange) {
            String statusKey = normalizeStatus(auction.getStatus());
            statusCounts.merge(statusKey, 1L, Long::sum);
        }
        List<SellerAuctionStatusCountDTO> auctionsByStatus = statusCounts
            .entrySet()
            .stream()
            .sorted(Comparator.<Map.Entry<String, Long>>comparingLong(Map.Entry::getValue).reversed().thenComparing(Map.Entry::getKey))
            .map(e -> new SellerAuctionStatusCountDTO(e.getKey(), e.getValue()))
            .toList();

        // 3. Finished auctions & winners filtered by auction.end_at
        List<Auction> auctionsEndedInRange = auctionRepository.findBySellerIdAndEndAtRange(sellerId, fromInstant, toExclusiveInstant);
        List<Auction> finishedAuctionsList = auctionsEndedInRange
            .stream()
            .filter(a -> FINISHED_AUCTION_STATUSES.contains(normalizeStatus(a.getStatus())))
            .toList();
        long finishedAuctions = finishedAuctionsList.size();

        long auctionsWithWinner = 0L;
        if (!finishedAuctionsList.isEmpty()) {
            Set<Long> finishedIds = finishedAuctionsList.stream().map(Auction::getId).collect(Collectors.toSet());
            auctionsWithWinner = auctionResultRepository
                .findAllById(finishedIds)
                .stream()
                .filter(r -> r.getWinningBidId() != null)
                .count();
        }

        BigDecimal successRate =
            finishedAuctions == 0L
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(auctionsWithWinner).divide(BigDecimal.valueOf(finishedAuctions), 2, RoundingMode.HALF_UP);

        // 4. Orders filtered by orders.created_at
        List<AuctionOrder> ordersInRange = auctionOrderRepository.findBySellerIdAndCreatedAtRange(
            sellerId,
            fromInstant,
            toExclusiveInstant
        );
        long totalOrders = ordersInRange.size();
        long completedOrders = ordersInRange
            .stream()
            .filter(o -> "COMPLETED".equalsIgnoreCase(o.getOrderStatus()))
            .count();

        BigDecimal totalOrderValue = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal paidValue = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        List<SellerRevenueByDayDTO> revenueByDay = List.of();
        List<SellerTopProductDTO> topProducts = List.of();

        if (!ordersInRange.isEmpty()) {
            Set<Long> orderAuctionIds = ordersInRange.stream().map(AuctionOrder::getAuctionId).collect(Collectors.toSet());
            Map<Long, AuctionResult> resultByAuctionId = auctionResultRepository
                .findAllById(orderAuctionIds)
                .stream()
                .collect(Collectors.toMap(AuctionResult::getAuctionId, Function.identity()));

            Set<Long> winningBidIds = resultByAuctionId
                .values()
                .stream()
                .map(AuctionResult::getWinningBidId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

            Map<Long, Bid> winningBidById = winningBidIds.isEmpty()
                ? Map.of()
                : bidRepository.findAllById(winningBidIds).stream().collect(Collectors.toMap(Bid::getId, Function.identity()));

            Map<Long, Auction> auctionById = auctionRepository
                .findAllById(orderAuctionIds)
                .stream()
                .collect(Collectors.toMap(Auction::getId, Function.identity()));

            Set<Long> orderProductIds = auctionById.values().stream().map(Auction::getProductId).collect(Collectors.toSet());
            Map<Long, Product> productById = productRepository
                .findAllById(orderProductIds)
                .stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

            List<Long> orderIds = ordersInRange.stream().map(AuctionOrder::getId).toList();
            List<Payment> payments = paymentRepository.findByOrderIdInOrderByCreatedAtDescIdDesc(orderIds);
            for (Payment payment : payments) {
                if (PAID_PAYMENT_STATUSES.contains(normalizeStatus(payment.getPaymentStatus())) && payment.getAmount() != null) {
                    paidValue = paidValue.add(payment.getAmount());
                }
            }
            paidValue = paidValue.setScale(2, RoundingMode.HALF_UP);

            Map<LocalDate, DayAccumulator> revenueMap = new TreeMap<>();
            Map<Long, SellerTopProductDTO> topProductMap = new HashMap<>();

            for (AuctionOrder order : ordersInRange) {
                AuctionResult result = resultByAuctionId.get(order.getAuctionId());
                Bid winningBid = result != null && result.getWinningBidId() != null ? winningBidById.get(result.getWinningBidId()) : null;
                BigDecimal winningPrice =
                    winningBid != null && winningBid.getBidAmount() != null ? winningBid.getBidAmount() : BigDecimal.ZERO;

                totalOrderValue = totalOrderValue.add(winningPrice);

                if (order.getCreatedAt() != null) {
                    LocalDate orderDay = order.getCreatedAt().atZone(ZoneOffset.UTC).toLocalDate();
                    revenueMap.computeIfAbsent(orderDay, k -> new DayAccumulator()).add(winningPrice);
                }

                Auction auction = auctionById.get(order.getAuctionId());
                Product product = auction != null ? productById.get(auction.getProductId()) : null;
                if (product != null && winningBid != null && winningBid.getBidAmount() != null) {
                    SellerTopProductDTO existing = topProductMap.get(product.getId());
                    if (existing == null || winningBid.getBidAmount().compareTo(existing.getWinningPrice()) > 0) {
                        topProductMap.put(
                            product.getId(),
                            new SellerTopProductDTO(
                                product.getId(),
                                product.getProductInformation(),
                                winningBid.getBidAmount().setScale(2, RoundingMode.HALF_UP)
                            )
                        );
                    }
                }
            }

            totalOrderValue = totalOrderValue.setScale(2, RoundingMode.HALF_UP);

            revenueByDay = revenueMap
                .entrySet()
                .stream()
                .map(e ->
                    new SellerRevenueByDayDTO(
                        e.getKey().toString(),
                        e.getValue().orderValue.setScale(2, RoundingMode.HALF_UP),
                        e.getValue().orderCount
                    )
                )
                .toList();

            topProducts = topProductMap
                .values()
                .stream()
                .sorted(
                    Comparator.comparing(SellerTopProductDTO::getWinningPrice).reversed().thenComparing(SellerTopProductDTO::getProductId)
                )
                .limit(TOP_PRODUCTS_LIMIT)
                .toList();
        }

        SellerStatisticsDTO dto = new SellerStatisticsDTO();
        dto.setTotalProducts(totalProducts);
        dto.setApprovedProducts(approvedProducts);
        dto.setTotalAuctions(totalAuctions);
        dto.setActiveAuctions(activeAuctions);
        dto.setFinishedAuctions(finishedAuctions);
        dto.setAuctionsWithWinner(auctionsWithWinner);
        dto.setTotalOrders(totalOrders);
        dto.setCompletedOrders(completedOrders);
        dto.setTotalOrderValue(totalOrderValue);
        dto.setPaidValue(paidValue);
        dto.setSuccessRate(successRate);
        dto.setRevenueByDay(revenueByDay);
        dto.setAuctionsByStatus(auctionsByStatus);
        dto.setTopProducts(topProducts);
        return dto;
    }

    private LocalDate parseIsoDate(String raw, String fieldName) {
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new BadRequestServiceException(
                "Tham số " + fieldName + " phải có định dạng ISO yyyy-MM-dd",
                ENTITY_NAME,
                "invaliddateformat"
            );
        }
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

    private static final class DayAccumulator {

        private BigDecimal orderValue = BigDecimal.ZERO;
        private long orderCount = 0L;

        private void add(BigDecimal amount) {
            this.orderValue = this.orderValue.add(amount);
            this.orderCount++;
        }
    }
}
