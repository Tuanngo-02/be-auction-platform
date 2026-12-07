package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PageResponseDTO;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nghiệp vụ Auction Admin (API 90–97, 99–102, 105, 106, 108–110).
 * <p>
 * Ràng buộc giữ nguyên DB: {@code auction_moderation} không có cột lý do nên mỗi thao tác trên phiên ghi thêm
 * 1 dòng {@code audit_log} dạng {@code AUCTION_<ACTION>#<auctionId>: <reason>}; lịch sử ghép lại theo admin,
 * mã phiên, loại thao tác và thời điểm gần nhất (±5 giây). {@code fraud_alert}/{@code report} không có cột trạng thái.
 */
@Service
@Transactional(readOnly = true)
public class AuctionAdminService {

    public static final String ENTITY_NAME = "auctionAdmin";
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Duration AUDIT_MATCH_WINDOW = Duration.ofSeconds(5);
    private static final int MIN_REASON_LENGTH = 5;
    private static final int MAX_REASON_LENGTH = 500;
    private static final String VALID = "VALID";
    private static final Set<String> CANCELLABLE = Set.of("SCHEDULED", "ACTIVE", "PAUSED", "PENDING_REVIEW");

    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final ImageAnalysisRepository imageAnalysisRepository;
    private final ProductModerationRepository productModerationRepository;
    private final CategoryRepository categoryRepository;
    private final AuctionRepository auctionRepository;
    private final AuctionModerationRepository auctionModerationRepository;
    private final BidRepository bidRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final FraudAlertRepository fraudAlertRepository;
    private final ReportRepository reportRepository;
    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final AiImageCheckService aiImageCheckService;
    private final AutoAuctionService autoAuctionService;
    private final ComplaintRepository complaintRepository;
    private final DisputeRepository disputeRepository;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;

    public AuctionAdminService(
        ProductRepository productRepository,
        ProductImageRepository productImageRepository,
        ImageAnalysisRepository imageAnalysisRepository,
        ProductModerationRepository productModerationRepository,
        CategoryRepository categoryRepository,
        AuctionRepository auctionRepository,
        AuctionModerationRepository auctionModerationRepository,
        BidRepository bidRepository,
        AuctionResultRepository auctionResultRepository,
        AuctionOrderRepository auctionOrderRepository,
        FraudAlertRepository fraudAlertRepository,
        ReportRepository reportRepository,
        AuditLogRepository auditLogRepository,
        UserRepository userRepository,
        NotificationService notificationService,
        AiImageCheckService aiImageCheckService,
        AutoAuctionService autoAuctionService,
        ComplaintRepository complaintRepository,
        DisputeRepository disputeRepository,
        WalletRepository walletRepository,
        WalletTransactionRepository walletTransactionRepository
    ) {
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.imageAnalysisRepository = imageAnalysisRepository;
        this.productModerationRepository = productModerationRepository;
        this.categoryRepository = categoryRepository;
        this.auctionRepository = auctionRepository;
        this.auctionModerationRepository = auctionModerationRepository;
        this.bidRepository = bidRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.fraudAlertRepository = fraudAlertRepository;
        this.reportRepository = reportRepository;
        this.auditLogRepository = auditLogRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.aiImageCheckService = aiImageCheckService;
        this.autoAuctionService = autoAuctionService;
        this.complaintRepository = complaintRepository;
        this.disputeRepository = disputeRepository;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
    }

    // ===================================================================== Overview

    public Map<String, Object> getOverview() {
        Instant weekAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        Map<String, Object> data = new LinkedHashMap<>();
        // Đếm trực tiếp trong DB thay vì nạp toàn bộ bảng products/auctions.
        data.put(
            "pendingProducts",
            productRepository.count((Specification<Product>) (root, query, cb) -> cb.equal(root.get("approvalStatus"), "PENDING"))
        );
        data.put("pendingAuctions", auctionRepository.countByStatus("PENDING_REVIEW"));
        data.put("activeAuctions", auctionRepository.countByStatus("ACTIVE"));
        data.put("pausedAuctions", auctionRepository.countByStatus("PAUSED"));
        data.put("openAlerts", fraudAlertRepository.count());
        data.put(
            "reportsLast7Days",
            reportRepository
                .findAll()
                .stream()
                .filter(r -> r.getCreatedAt() != null && r.getCreatedAt().isAfter(weekAgo))
                .count()
        );
        return data;
    }

    // ===================================================================== Products

    public PageResponseDTO<Map<String, Object>> listProducts(
        String approvalStatus,
        String aiCheckStatus,
        String keyword,
        Long categoryId,
        int page,
        int size
    ) {
        String statusFilter = StringUtils.isBlank(approvalStatus) ? "PENDING" : approvalStatus.trim().toUpperCase(Locale.ROOT);
        String aiFilter = StringUtils.isBlank(aiCheckStatus) ? null : aiCheckStatus.trim().toUpperCase(Locale.ROOT);
        String kw = StringUtils.isBlank(keyword) ? null : keyword.trim().toLowerCase(Locale.ROOT);

        List<Product> products = productRepository
            .findAll()
            .stream()
            .filter(p -> "ALL".equals(statusFilter) || statusFilter.equals(p.getApprovalStatus()))
            .filter(p -> categoryId == null || categoryId.equals(p.getCategoryId()))
            .filter(p -> kw == null || StringUtils.containsIgnoreCase(p.getProductInformation(), kw))
            .sorted(Comparator.comparing(Product::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .toList();

        ProductContext ctx = loadProductContext(products);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Product p : products) {
            String ai = ctx.aiStatus(p.getId());
            if (aiFilter != null && !aiFilter.equals(ai)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("productId", p.getId());
            row.put("productInformation", p.getProductInformation());
            row.put("productName", ProductInfoFormat.parse(p.getProductInformation()).name());
            row.put("thumbnailUrl", ctx.thumbnail(p.getId()));
            row.put("categoryName", ctx.categoryName(p.getCategoryId()));
            row.put("condition", p.getCondition());
            row.put("sellerId", p.getSellerId());
            row.put("sellerName", userName(p.getSellerId()));
            row.put("aiCheckStatus", ai);
            row.put("approvalStatus", p.getApprovalStatus());
            row.put("createdAt", p.getCreatedAt());
            row.put("imageCount", ctx.images(p.getId()).size());
            rows.add(row);
        }
        return paginate(rows, page, size);
    }

    public Map<String, Object> getProductDetail(Long productId) {
        Product p = findProduct(productId);
        ProductContext ctx = loadProductContext(List.of(p));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("productId", p.getId());
        data.put("productInformation", p.getProductInformation());
        putProductInfo(data, p);
        data.put("categoryId", p.getCategoryId());
        data.put("categoryName", ctx.categoryName(p.getCategoryId()));
        data.put("approvalStatus", p.getApprovalStatus());
        data.put("aiCheckStatus", ctx.aiStatus(p.getId()));
        data.put("createdAt", p.getCreatedAt());
        data.put("seller", sellerProfile(p.getSellerId()));
        data.put("proposedAuction", proposedAuction(p.getId()));

        List<Map<String, Object>> images = new ArrayList<>();
        for (ProductImage img : ctx.images(p.getId())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("imageId", img.getId());
            m.put("imageUrl", img.getImageUrl());
            ImageAnalysis analysis = ctx.analysisByImageId.get(img.getId());
            m.put("isAiGenerated", analysis == null ? null : analysis.getIsAiGenerated());
            m.put("aiProbability", analysis == null ? null : analysis.getAiProbability());
            m.put("needsManualReview", aiImageCheckService.isNeedsManualReview(analysis));
            images.add(m);
        }
        data.put("images", images);

        data.put(
            "moderationHistory",
            productModerationRepository
                .findByProductIdOrderByCreatedAtDescIdDesc(p.getId())
                .stream()
                .map(this::toProductModerationMap)
                .toList()
        );
        data.put(
            "linkedAuctions",
            auctionRepository
                .findAll()
                .stream()
                .filter(a -> p.getId().equals(a.getProductId()))
                .map(a -> Map.<String, Object>of("auctionId", a.getId(), "status", a.getStatus()))
                .toList()
        );
        return data;
    }

    @Transactional
    public Map<String, Object> moderateProduct(Long productId, String decision, String reason) {
        User admin = currentUser();
        // Khóa dòng sản phẩm: seller sửa song song (SellerProductService cũng FOR UPDATE) sẽ chờ quyết định duyệt xong.
        Product p = productRepository
            .findByIdForUpdate(productId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm"));
        String normalized = normalizeDecision(decision);
        if (!"PENDING".equals(p.getApprovalStatus())) {
            throw bad("Chỉ xét duyệt sản phẩm đang ở trạng thái chờ duyệt", "productnotpending");
        }
        ProductContext ctx = loadProductContext(List.of(p));
        String aiStatus = ctx.aiStatus(p.getId());
        if (!AiImageCheckService.STATUS_PASSED.equals(aiStatus) && !AiImageCheckService.STATUS_NEEDS_REVIEW.equals(aiStatus)) {
            throw bad("Ảnh sản phẩm chưa đạt kiểm tra AI, chưa thể xét duyệt", "aicheckfailed");
        }
        String cleanReason = StringUtils.trimToNull(reason);
        if ("REJECT".equals(normalized)) {
            requireReason(cleanReason);
        }

        ProductModeration moderation = new ProductModeration();
        moderation.setProductId(p.getId());
        moderation.setAdminId(admin.getId());
        moderation.setDecision(normalized);
        moderation.setNote(cleanReason);
        moderation.setCreatedAt(Instant.now());
        productModerationRepository.save(moderation);

        p.setApprovalStatus("APPROVE".equals(normalized) ? "APPROVED" : "REJECTED");
        productRepository.save(p);
        if ("APPROVE".equals(normalized)) {
            // Phiên tự động (SEL-02) chuyển sang chờ xét duyệt phiên ngay khi sản phẩm được duyệt
            autoAuctionService.activateForApprovedProduct(p.getId());
        }

        writeAudit(admin.getId(), "PRODUCT_" + normalized + "#" + p.getId(), cleanReason);
        notificationService.notify(
            p.getSellerId(),
            "MODERATION",
            "APPROVE".equals(normalized)
                ? "Sản phẩm #PRD-" + p.getId() + " đã được duyệt."
                : "Sản phẩm #PRD-" + p.getId() + " bị từ chối: " + cleanReason
        );
        return Map.of("productId", p.getId(), "approvalStatus", p.getApprovalStatus());
    }

    // ===================================================================== Auctions

    public PageResponseDTO<Map<String, Object>> listAuctions(
        String status,
        Long sellerId,
        String keyword,
        LocalDate fromDate,
        LocalDate toDate,
        int page,
        int size
    ) {
        String statusFilter = StringUtils.isBlank(status) ? null : status.trim().toUpperCase(Locale.ROOT);
        Instant from = fromDate == null ? null : fromDate.atStartOfDay(VN_ZONE).toInstant();
        Instant to = toDate == null ? null : toDate.plusDays(1).atStartOfDay(VN_ZONE).toInstant();
        String kw = StringUtils.isBlank(keyword) ? null : keyword.trim().toLowerCase(Locale.ROOT);

        // Lọc + phân trang trong DB (trước đây nạp toàn bộ products/auctions/fraud_alert rồi lọc trong bộ nhớ).
        Specification<Auction> spec = (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> predicates = new ArrayList<>();
            if (statusFilter != null && !"ALL".equals(statusFilter)) {
                if ("FINISHED".equals(statusFilter)) {
                    // Dữ liệu seed cũ dùng ENDED cho phiên đã kết thúc (xem normalizeStatus).
                    predicates.add(root.get("status").in("FINISHED", "ENDED"));
                } else if ("ENDED".equals(statusFilter)) {
                    // Trạng thái sau chuẩn hóa không bao giờ là ENDED -> không khớp phiên nào (giữ hành vi cũ).
                    predicates.add(cb.disjunction());
                } else {
                    predicates.add(cb.equal(root.get("status"), statusFilter));
                }
            }
            if (sellerId != null || kw != null) {
                jakarta.persistence.criteria.Join<Auction, Product> product = root.join("product");
                if (sellerId != null) {
                    predicates.add(cb.equal(product.get("sellerId"), sellerId));
                }
                if (kw != null) {
                    predicates.add(cb.like(cb.lower(product.get("productInformation")), "%" + escapeLike(kw) + "%", '\\'));
                }
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("startAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThan(root.get("startAt"), to));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        Page<Auction> auctionPage = auctionRepository.findAll(
            spec,
            PageRequest.of(safePage, safeSize, Sort.by(Sort.Order.desc("startAt"), Sort.Order.desc("id")))
        );
        List<Auction> auctions = auctionPage.getContent();
        if (auctions.isEmpty()) {
            return new PageResponseDTO<>(new ArrayList<>(), auctionPage.getTotalElements(), safePage, safeSize);
        }

        List<Long> auctionIds = auctions.stream().map(Auction::getId).toList();
        Map<Long, Product> productById = productRepository
            .findAllById(auctions.stream().map(Auction::getProductId).filter(Objects::nonNull).distinct().toList())
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));
        ProductContext ctx = loadProductContext(productById.values());
        Map<Long, Long> alertCount = fraudAlertRepository
            .findByAuctionIdInOrderByCreatedAtDescIdDesc(auctionIds)
            .stream()
            .collect(Collectors.groupingBy(FraudAlert::getAuctionId, Collectors.counting()));
        Map<Long, BidRepository.AuctionBidStatsProjection> bidStats = bidRepository
            .findBidStatsByAuctionIdsAndValidityStatus(auctionIds, VALID)
            .stream()
            .collect(Collectors.toMap(BidRepository.AuctionBidStatsProjection::getAuctionId, Function.identity()));
        Map<Long, String> sellerNames = userNames(productById.values().stream().map(Product::getSellerId).toList());

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Auction a : auctions) {
            Product p = productById.get(a.getProductId());
            BidRepository.AuctionBidStatsProjection stats = bidStats.get(a.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("auctionId", a.getId());
            row.put("productId", a.getProductId());
            row.put("productInformation", p == null ? null : p.getProductInformation());
            row.put("productName", p == null ? null : ProductInfoFormat.parse(p.getProductInformation()).name());
            row.put("thumbnailUrl", ctx.thumbnail(a.getProductId()));
            row.put("sellerId", p == null ? null : p.getSellerId());
            row.put("sellerName", p == null ? null : sellerNames.get(p.getSellerId()));
            row.put("startingPrice", a.getStartingPrice());
            row.put("currentPrice", stats != null && stats.getMaxBidAmount() != null ? stats.getMaxBidAmount() : a.getStartingPrice());
            row.put("bidCount", stats == null ? 0L : stats.getBidCount());
            row.put("startAt", a.getStartAt());
            row.put("endAt", a.getEndAt());
            row.put("status", normalizeStatus(a.getStatus()));
            row.put("alertCount", alertCount.getOrDefault(a.getId(), 0L));
            rows.add(row);
        }
        return new PageResponseDTO<>(rows, auctionPage.getTotalElements(), safePage, safeSize);
    }

    /** Nạp tên hiển thị của nhiều người dùng trong 1 truy vấn. */
    private Map<Long, String> userNames(Collection<Long> userIds) {
        List<Long> ids = userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> names = new HashMap<>();
        for (User u : userRepository.findAllById(ids)) {
            names.put(u.getId(), displayName(u));
        }
        return names;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public Map<String, Object> getAuctionDetail(Long auctionId) {
        Auction a = findAuction(auctionId);
        Product p = productRepository.findById(a.getProductId()).orElse(null);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", a.getId());
        data.put("status", normalizeStatus(a.getStatus()));
        data.put("startingPrice", a.getStartingPrice());
        data.put("reservePrice", a.getReservePrice());
        data.put("bidIncrement", a.getBidIncrement());
        data.put("startAt", a.getStartAt());
        data.put("endAt", a.getEndAt());
        data.put("currentPrice", currentPrice(a));
        data.put("bidCount", bidRepository.countByAuctionIdAndValidityStatus(a.getId(), VALID));
        data.put("bidderCount", bidRepository.countDistinctBidderIdByAuctionIdAndValidityStatus(a.getId(), VALID));
        data.put("auctionType", "ENGLISH");
        data.put(
            "durationHours",
            a.getStartAt() == null || a.getEndAt() == null ? null : Duration.between(a.getStartAt(), a.getEndAt()).toHours()
        );

        Map<String, Object> product = new LinkedHashMap<>();
        Map<String, Object> seller = new LinkedHashMap<>();
        if (p != null) {
            ProductContext ctx = loadProductContext(List.of(p));
            product.put("productId", p.getId());
            product.put("productInformation", p.getProductInformation());
            putProductInfo(product, p);
            product.put("approvalStatus", p.getApprovalStatus());
            product.put("aiCheckStatus", ctx.aiStatus(p.getId()));
            product.put("categoryId", p.getCategoryId());
            product.put("categoryName", ctx.categoryName(p.getCategoryId()));
            product.put(
                "images",
                ctx
                    .images(p.getId())
                    .stream()
                    .map(i -> Map.<String, Object>of("imageId", i.getId(), "imageUrl", i.getImageUrl()))
                    .toList()
            );
            seller.putAll(sellerProfile(p.getSellerId()));
            data.put("scheduleConflicts", scheduleConflicts(a, p.getCategoryId()));
        }
        data.put("product", product);
        data.put("seller", seller);
        data.put("moderationHistory", auctionHistory(a.getId()));
        data.put(
            "fraudAlerts",
            fraudAlertRepository.findByAuctionIdOrderByCreatedAtDescIdDesc(a.getId()).stream().map(this::toAlertSummary).toList()
        );
        data.put("recentBids", recentBids(a.getId(), 10));
        return data;
    }

    @Transactional
    public Map<String, Object> moderateAuction(Long auctionId, String decision, String reason) {
        User admin = currentUser();
        Auction a = lockAuction(auctionId);
        String normalized = normalizeDecision(decision);
        if (!"PENDING_REVIEW".equals(a.getStatus())) {
            throw bad("Chỉ xét duyệt phiên đang chờ duyệt", "auctionnotpending");
        }
        Product p = findProduct(a.getProductId());
        if (!"APPROVED".equals(p.getApprovalStatus())) {
            throw bad("Sản phẩm của phiên chưa được duyệt", "productnotapproved");
        }
        String cleanReason = StringUtils.trimToNull(reason);
        if ("REJECT".equals(normalized)) {
            requireReason(cleanReason);
            a.setStatus("REJECTED");
        } else {
            Instant now = Instant.now();
            boolean running = a.getStartAt() != null && !a.getStartAt().isAfter(now) && a.getEndAt() != null && a.getEndAt().isAfter(now);
            a.setStatus(running ? "ACTIVE" : "SCHEDULED");
        }
        auctionRepository.save(a);
        recordAuctionAction(admin, a, normalized, cleanReason, p.getSellerId());
        return Map.of("auctionId", a.getId(), "status", a.getStatus());
    }

    @Transactional
    public Map<String, Object> pauseAuction(Long auctionId, String reason) {
        User admin = currentUser();
        String cleanReason = requireReason(reason);
        Auction a = lockAuction(auctionId);
        if (!"ACTIVE".equals(a.getStatus())) {
            throw bad("Chỉ tạm dừng được phiên đang diễn ra", "auctionnotactive");
        }
        a.setStatus("PAUSED");
        auctionRepository.save(a);
        recordAuctionAction(admin, a, "PAUSE", cleanReason, sellerIdOf(a));
        return Map.of("auctionId", a.getId(), "status", a.getStatus());
    }

    @Transactional
    public Map<String, Object> cancelAuction(Long auctionId, String reason) {
        User admin = currentUser();
        String cleanReason = requireReason(reason);
        Auction a = lockAuction(auctionId);
        if (!CANCELLABLE.contains(a.getStatus())) {
            throw bad("Không thể hủy phiên ở trạng thái hiện tại", "auctionnotcancellable");
        }
        a.setStatus("CANCELLED");
        auctionRepository.save(a);
        refundTopBidHold(a, cleanReason);
        recordAuctionAction(admin, a, "CANCEL", cleanReason, sellerIdOf(a));
        return Map.of("auctionId", a.getId(), "status", a.getStatus());
    }

    /**
     * Người giữ giá cao nhất đang bị giữ (BID_HOLD) toàn bộ số tiền đã đặt; khi phiên bị hủy phải hoàn lại (BID_REFUND).
     * Tiền cọc được job {@code AuctionDepositService.releaseDepositsOfClosedAuctions} giải phóng riêng.
     * An toàn khi đặt giá song song: cả hai luồng đều khóa dòng auction (FOR UPDATE) nên chạy tuần tự.
     */
    private void refundTopBidHold(Auction auction, String reason) {
        Optional<Bid> topBid = bidRepository.findTopByAuctionIdAndValidityStatusOrderByBidAmountDescPlacedAtAsc(auction.getId(), VALID);
        if (topBid.isEmpty()) {
            return;
        }
        Bid bid = topBid.orElseThrow();
        Instant now = Instant.now();
        walletRepository.findByUserIdForUpdate(bid.getBidderId()).ifPresent(wallet -> {
            wallet.setCoinBalance(wallet.getCoinBalance().add(bid.getBidAmount()));
            walletRepository.save(wallet);

            WalletTransaction refundTx = new WalletTransaction();
            refundTx.setWalletId(wallet.getId());
            refundTx.setTransactionType(WalletService.TYPE_BID_REFUND);
            refundTx.setAmount(bid.getBidAmount());
            refundTx.setStatus("SUCCESS");
            refundTx.setDescription("Hoàn tiền giữ giá do phiên đấu giá #" + auction.getId() + " bị hủy");
            refundTx.setCreatedAt(now);
            walletTransactionRepository.save(refundTx);
        });
        notificationService.notify(
            bid.getBidderId(),
            "AUCTION_CANCELLED",
            "Phiên đấu giá #" +
                auction.getId() +
                " đã bị quản trị viên hủy (lý do: " +
                reason +
                "). Số tiền giữ cho giá đặt " +
                bid.getBidAmount() +
                " đã được hoàn về ví của bạn."
        );
    }

    @Transactional
    public Map<String, Object> resumeAuction(Long auctionId, String reason, Instant newEndAt) {
        User admin = currentUser();
        String cleanReason = requireReason(reason);
        if (newEndAt == null || !newEndAt.isAfter(Instant.now())) {
            throw bad("Thời gian kết thúc mới phải ở tương lai", "invalidendat");
        }
        Auction a = lockAuction(auctionId);
        if (!"PAUSED".equals(a.getStatus())) {
            throw bad("Chỉ tiếp tục được phiên đang tạm dừng", "auctionnotpaused");
        }
        a.setStatus("ACTIVE");
        a.setEndAt(newEndAt);
        auctionRepository.save(a);
        recordAuctionAction(admin, a, "RESUME", cleanReason, sellerIdOf(a));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", a.getId());
        data.put("status", a.getStatus());
        data.put("endAt", a.getEndAt());
        return data;
    }

    public Map<String, Object> getAuctionResult(Long auctionId) {
        Auction a = findAuction(auctionId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", a.getId());
        data.put("status", normalizeStatus(a.getStatus()));
        Optional<Bid> highest = bidRepository
            .findAllByAuctionIdOrderByPlacedAtDescIdDesc(a.getId())
            .stream()
            .filter(b -> VALID.equals(b.getValidityStatus()))
            .max(Comparator.comparing(Bid::getBidAmount));
        Optional<Bid> winning = auctionResultRepository
            .findById(a.getId())
            .map(AuctionResult::getWinningBidId)
            .flatMap(bidRepository::findById);
        data.put("hasWinner", winning.isPresent());
        data.put("winningBidId", winning.map(Bid::getId).orElse(null));
        data.put("winnerId", winning.map(Bid::getBidderId).orElse(null));
        data.put("winnerAlias", winning.map(b -> SellerAuctionService.formatBidderAlias(b.getBidderId())).orElse(null));
        data.put("winningPrice", winning.map(Bid::getBidAmount).orElse(null));
        Optional<AuctionOrder> order = auctionOrderRepository
            .findAll()
            .stream()
            .filter(o -> a.getId().equals(o.getAuctionId()))
            .findFirst();
        data.put("orderId", order.map(AuctionOrder::getId).orElse(null));
        data.put("orderStatus", order.map(AuctionOrder::getOrderStatus).orElse(null));
        data.put("totalBids", bidRepository.countByAuctionIdAndValidityStatus(a.getId(), VALID));
        data.put("highestValidBid", highest.map(Bid::getBidAmount).orElse(null));
        boolean consistent = winning
            .map(
                w ->
                    a.getId().equals(w.getAuctionId()) &&
                    VALID.equals(w.getValidityStatus()) &&
                    highest.map(h -> h.getBidAmount().compareTo(w.getBidAmount()) == 0).orElse(false)
            )
            .orElse(highest.isEmpty());
        data.put("consistent", consistent);
        return data;
    }

    // ===================================================================== Fraud alerts & reports

    public PageResponseDTO<Map<String, Object>> listFraudAlerts(Long auctionId, int page, int size) {
        List<Map<String, Object>> rows = fraudAlertRepository
            .findAll()
            .stream()
            .filter(f -> auctionId == null || auctionId.equals(f.getAuctionId()))
            .sorted(Comparator.comparing(FraudAlert::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(f -> {
                Map<String, Object> row = toAlertSummary(f);
                row.put("auctionId", f.getAuctionId());
                row.put("productInformation", productInfoOfAuction(f.getAuctionId()));
                row.put("status", "OPEN");
                return row;
            })
            .toList();
        return paginate(rows, page, size);
    }

    public Map<String, Object> getFraudAlertDetail(Long alertId) {
        FraudAlert f = fraudAlertRepository.findById(alertId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy cảnh báo"));
        Map<String, Object> data = toAlertSummary(f);
        data.put("auctionId", f.getAuctionId());
        data.put(
            "auctionStatus",
            auctionRepository
                .findById(f.getAuctionId())
                .map(a -> normalizeStatus(a.getStatus()))
                .orElse(null)
        );
        data.put("productInformation", productInfoOfAuction(f.getAuctionId()));
        data.put("status", "OPEN");
        Instant center = f.getCreatedAt() == null ? Instant.now() : f.getCreatedAt();
        Instant from = center.minus(30, ChronoUnit.MINUTES);
        Instant to = center.plus(30, ChronoUnit.MINUTES);
        List<Map<String, Object>> related = bidRepository
            .findAllByAuctionIdOrderByPlacedAtDescIdDesc(f.getAuctionId())
            .stream()
            .filter(b -> b.getPlacedAt() != null && !b.getPlacedAt().isBefore(from) && !b.getPlacedAt().isAfter(to))
            .limit(50)
            .map(this::toBidMap)
            .toList();
        data.put("relatedBids", related);
        return data;
    }

    public PageResponseDTO<Map<String, Object>> listReports(Long auctionId, int page, int size) {
        List<Map<String, Object>> rows = reportRepository
            .findAll()
            .stream()
            .filter(r -> auctionId == null || auctionId.equals(r.getAuctionId()))
            .sorted(Comparator.comparing(Report::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(r -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("reportId", r.getId());
                row.put("auctionId", r.getAuctionId());
                row.put("productInformation", productInfoOfAuction(r.getAuctionId()));
                row.put(
                    "auctionStatus",
                    auctionRepository
                        .findById(r.getAuctionId())
                        .map(a -> normalizeStatus(a.getStatus()))
                        .orElse(null)
                );
                row.put("reporterId", r.getReporterId());
                row.put("reporterName", userName(r.getReporterId()));
                row.put("contentPreview", StringUtils.abbreviate(r.getReportContent(), 120));
                row.put("status", null);
                row.put("createdAt", r.getCreatedAt());
                return row;
            })
            .toList();
        return paginate(rows, page, size);
    }

    public Map<String, Object> getReportDetail(Long reportId) {
        Report r = reportRepository.findById(reportId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy báo cáo vi phạm"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reportId", r.getId());
        data.put("reportContent", r.getReportContent());
        Map<String, Object> reporter = new LinkedHashMap<>();
        reporter.put("id", r.getReporterId());
        reporter.put("fullName", userName(r.getReporterId()));
        data.put("reporter", reporter);
        data.put("createdAt", r.getCreatedAt());
        data.put("status", null);
        Map<String, Object> auction = new LinkedHashMap<>();
        auctionRepository.findById(r.getAuctionId()).ifPresent(a -> {
            auction.put("auctionId", a.getId());
            auction.put("status", normalizeStatus(a.getStatus()));
            auction.put("productInformation", productInfoOfAuction(a.getId()));
            auction.put("sellerName", userName(sellerIdOf(a)));
        });
        data.put("auction", auction);
        data.put(
            "relatedAlerts",
            fraudAlertRepository.findByAuctionIdOrderByCreatedAtDescIdDesc(r.getAuctionId()).stream().map(this::toAlertSummary).toList()
        );
        data.put("recentBids", recentBids(r.getAuctionId(), 10));
        return data;
    }

    // ===================================================================== Supplement & history

    @Transactional
    public Map<String, Object> createSupplementRequest(String targetType, Long targetId, String content) {
        User admin = currentUser();
        String cleanContent = StringUtils.trimToNull(content);
        if (cleanContent == null || cleanContent.length() < MIN_REASON_LENGTH || cleanContent.length() > MAX_REASON_LENGTH) {
            throw bad("Nội dung yêu cầu bổ sung phải từ 5 đến 500 ký tự", "invalidcontent");
        }
        if (targetId == null) {
            throw bad("Thiếu đối tượng cần bổ sung hồ sơ", "missingtarget");
        }
        String type = StringUtils.upperCase(StringUtils.trimToEmpty(targetType), Locale.ROOT);
        Map<String, Object> data = new LinkedHashMap<>();
        if ("PRODUCT".equals(type)) {
            Product p = findProduct(targetId);
            if (!Set.of("PENDING", "REJECTED").contains(p.getApprovalStatus())) {
                throw bad("Chỉ yêu cầu bổ sung cho sản phẩm đang chờ duyệt hoặc bị từ chối", "productnotsupplementable");
            }
            ProductModeration m = new ProductModeration();
            m.setProductId(p.getId());
            m.setAdminId(admin.getId());
            m.setDecision("REQUEST_SUPPLEMENT");
            m.setNote(cleanContent);
            m.setCreatedAt(Instant.now());
            m = productModerationRepository.save(m);
            p.setApprovalStatus("WAITING_SUPPLEMENT");
            productRepository.save(p);
            writeAudit(admin.getId(), "PRODUCT_REQUEST_SUPPLEMENT#" + p.getId(), cleanContent);
            notificationService.notify(p.getSellerId(), "MODERATION", "Sản phẩm #PRD-" + p.getId() + " cần bổ sung hồ sơ: " + cleanContent);
            data.put("moderationId", m.getId());
            data.put("decision", "REQUEST_SUPPLEMENT");
            data.put("approvalStatus", p.getApprovalStatus());
        } else if ("AUCTION".equals(type)) {
            Auction a = lockAuction(targetId);
            if (!"PENDING_REVIEW".equals(a.getStatus())) {
                throw bad("Chỉ yêu cầu bổ sung cho phiên đang chờ duyệt", "auctionnotpending");
            }
            a.setStatus("DRAFT");
            auctionRepository.save(a);
            AuctionModeration m = recordAuctionAction(admin, a, "REQUEST_SUPPLEMENT", cleanContent, sellerIdOf(a));
            data.put("moderationId", m.getId());
            data.put("decision", "REQUEST_SUPPLEMENT");
            data.put("auctionStatus", a.getStatus());
        } else {
            throw bad("targetType chỉ nhận PRODUCT hoặc AUCTION", "invalidtargettype");
        }
        return data;
    }

    public PageResponseDTO<Map<String, Object>> getModerationHistory(
        String targetType,
        Long targetId,
        Long adminId,
        LocalDate fromDate,
        LocalDate toDate,
        int page,
        int size
    ) {
        String type = StringUtils.isBlank(targetType) ? null : targetType.trim().toUpperCase(Locale.ROOT);
        Instant from = fromDate == null ? null : fromDate.atStartOfDay(VN_ZONE).toInstant();
        Instant to = toDate == null ? null : toDate.plusDays(1).atStartOfDay(VN_ZONE).toInstant();
        List<Map<String, Object>> rows = new ArrayList<>();

        if (type == null || "PRODUCT".equals(type)) {
            Map<Long, Product> products = productRepository
                .findAll()
                .stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
            for (ProductModeration m : productModerationRepository.findAll()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("actionId", "P-" + m.getId());
                row.put("targetType", "PRODUCT");
                row.put("targetId", m.getProductId());
                Product p = products.get(m.getProductId());
                row.put("targetName", p == null ? null : p.getProductInformation());
                row.put("actionType", m.getDecision());
                row.put("adminId", m.getAdminId());
                row.put("adminName", userName(m.getAdminId()));
                row.put("reason", m.getNote());
                row.put("actionTime", m.getCreatedAt());
                rows.add(row);
            }
        }
        if (type == null || "AUCTION".equals(type)) {
            List<AuditLog> auctionAudits = auditLogRepository.findByActionStartingWithOrderByActionTimeDescIdDesc("AUCTION_");
            for (AuctionModeration m : auctionModerationRepository.findAll()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("actionId", "A-" + m.getId());
                row.put("targetType", "AUCTION");
                row.put("targetId", m.getAuctionId());
                row.put("targetName", productInfoOfAuction(m.getAuctionId()));
                row.put("actionType", m.getActionType());
                row.put("adminId", m.getAdminId());
                row.put("adminName", userName(m.getAdminId()));
                row.put("reason", AuditReasonMatcher.findReason(auctionAudits, m));
                row.put("actionTime", m.getCreatedAt());
                rows.add(row);
            }
        }

        List<Map<String, Object>> filtered = rows
            .stream()
            .filter(r -> targetId == null || targetId.equals(r.get("targetId")))
            .filter(r -> adminId == null || adminId.equals(r.get("adminId")))
            .filter(r -> {
                Instant t = (Instant) r.get("actionTime");
                return (from == null || (t != null && !t.isBefore(from))) && (to == null || (t != null && t.isBefore(to)));
            })
            .sorted(Comparator.comparing(r -> (Instant) r.get("actionTime"), Comparator.nullsLast(Comparator.reverseOrder())))
            .toList();
        return paginate(filtered, page, size);
    }

    // ===================================================================== Statistics

    public Map<String, Object> getStatistics(LocalDate fromDate, LocalDate toDate) {
        if (fromDate == null || toDate == null) {
            throw bad("Vui lòng chọn khoảng thời gian thống kê", "missingdaterange");
        }
        if (fromDate.isAfter(toDate)) {
            throw bad("Ngày bắt đầu phải trước hoặc bằng ngày kết thúc", "invaliddaterange");
        }
        if (ChronoUnit.DAYS.between(fromDate, toDate) > 366) {
            throw bad("Khoảng thống kê tối đa 366 ngày", "daterangetoolong");
        }
        Instant from = fromDate.atStartOfDay(VN_ZONE).toInstant();
        Instant to = toDate.plusDays(1).atStartOfDay(VN_ZONE).toInstant();

        List<Product> products = productRepository
            .findAll()
            .stream()
            .filter(p -> within(p.getCreatedAt(), from, to))
            .toList();
        List<Auction> auctions = auctionRepository
            .findAll()
            .stream()
            .filter(a -> within(a.getStartAt(), from, to))
            .toList();
        Set<Long> auctionIds = auctions.stream().map(Auction::getId).collect(Collectors.toSet());
        List<AuctionOrder> orders = auctionOrderRepository
            .findAll()
            .stream()
            .filter(o -> within(o.getCreatedAt(), from, to))
            .toList();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("totalProducts", products.size());
        data.put("productsByApproval", countBy(products.stream().map(Product::getApprovalStatus)));
        data.put("totalAuctions", auctions.size());
        data.put("auctionsByStatus", countBy(auctions.stream().map(a -> normalizeStatus(a.getStatus()))));
        data.put(
            "totalBids",
            bidRepository
                .findAll()
                .stream()
                .filter(b -> auctionIds.contains(b.getAuctionId()))
                .count()
        );
        data.put(
            "totalAlerts",
            fraudAlertRepository
                .findAll()
                .stream()
                .filter(f -> within(f.getCreatedAt(), from, to))
                .count()
        );
        data.put(
            "totalReports",
            reportRepository
                .findAll()
                .stream()
                .filter(r -> within(r.getCreatedAt(), from, to))
                .count()
        );
        data.put("totalOrders", orders.size());
        BigDecimal orderValue = BigDecimal.ZERO;
        for (AuctionOrder o : orders) {
            BigDecimal price = auctionResultRepository
                .findById(o.getAuctionId())
                .map(AuctionResult::getWinningBidId)
                .flatMap(bidRepository::findById)
                .map(Bid::getBidAmount)
                .orElse(BigDecimal.ZERO);
            orderValue = orderValue.add(price);
        }
        data.put("totalOrderValue", orderValue);

        Map<LocalDate, Long> byDay = auctions
            .stream()
            .collect(Collectors.groupingBy(a -> LocalDate.ofInstant(a.getStartAt(), VN_ZONE), TreeMap::new, Collectors.counting()));
        List<Map<String, Object>> auctionsByDay = new ArrayList<>();
        for (LocalDate d = fromDate; !d.isAfter(toDate); d = d.plusDays(1)) {
            auctionsByDay.add(Map.of("date", d.toString(), "count", byDay.getOrDefault(d, 0L)));
        }
        data.put("auctionsByDay", auctionsByDay);

        Map<Long, Product> productById = productRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<Long, String> categoryNames = categoryRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(Category::getId, Category::getCategoryName));
        Map<String, Long> byCategory = auctions
            .stream()
            .map(a -> productById.get(a.getProductId()))
            .filter(Objects::nonNull)
            .collect(Collectors.groupingBy(p -> categoryNames.getOrDefault(p.getCategoryId(), "Khác"), Collectors.counting()));
        data.put(
            "topCategories",
            byCategory
                .entrySet()
                .stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5)
                .map(e -> Map.<String, Object>of("categoryName", e.getKey(), "auctionCount", e.getValue()))
                .toList()
        );
        data.put("calculatedAt", Instant.now());
        return data;
    }

    // ===================================================================== Helpers

    private AuctionModeration recordAuctionAction(User admin, Auction a, String actionType, String reason, Long sellerId) {
        AuctionModeration m = new AuctionModeration();
        m.setAuctionId(a.getId());
        m.setAdminId(admin.getId());
        m.setActionType(actionType);
        m.setCreatedAt(Instant.now());
        m = auctionModerationRepository.save(m);
        writeAudit(admin.getId(), "AUCTION_" + actionType + "#" + a.getId(), reason);
        if (sellerId != null) {
            String text = switch (actionType) {
                case "APPROVE" -> "Phiên #AUC-" + a.getId() + " đã được duyệt.";
                case "REJECT" -> "Phiên #AUC-" + a.getId() + " bị từ chối: " + reason;
                case "PAUSE" -> "Phiên #AUC-" + a.getId() + " bị tạm dừng: " + reason;
                case "RESUME" -> "Phiên #AUC-" + a.getId() + " đã được tiếp tục.";
                case "CANCEL" -> "Phiên #AUC-" + a.getId() + " đã bị hủy: " + reason;
                default -> "Phiên #AUC-" + a.getId() + " cần bổ sung hồ sơ: " + reason;
            };
            notificationService.notify(sellerId, "MODERATION", text);
        }
        return m;
    }

    private void writeAudit(Long actorId, String action, String reason) {
        AuditLog log = new AuditLog();
        log.setActorId(actorId);
        log.setAction(StringUtils.abbreviate(reason == null ? action : action + ": " + reason, 255));
        log.setActionTime(Instant.now());
        auditLogRepository.save(log);
    }

    private List<Map<String, Object>> auctionHistory(Long auctionId) {
        List<AuditLog> audits = auditLogRepository.findByActionStartingWithOrderByActionTimeDescIdDesc("AUCTION_");
        return auctionModerationRepository
            .findAll()
            .stream()
            .filter(m -> auctionId.equals(m.getAuctionId()))
            .sorted(Comparator.comparing(AuctionModeration::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(m -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("actionType", m.getActionType());
                row.put("adminId", m.getAdminId());
                row.put("adminName", userName(m.getAdminId()));
                row.put("reason", AuditReasonMatcher.findReason(audits, m));
                row.put("actionTime", m.getCreatedAt());
                return row;
            })
            .toList();
    }

    private List<Map<String, Object>> recentBids(Long auctionId, int limit) {
        return bidRepository.findAllByAuctionIdOrderByPlacedAtDescIdDesc(auctionId).stream().limit(limit).map(this::toBidMap).toList();
    }

    private Map<String, Object> toBidMap(Bid b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bidId", b.getId());
        m.put("bidderAlias", SellerAuctionService.formatBidderAlias(b.getBidderId()));
        m.put("bidAmount", b.getBidAmount());
        m.put("placedAt", b.getPlacedAt());
        m.put("validityStatus", b.getValidityStatus());
        return m;
    }

    private Map<String, Object> toAlertSummary(FraudAlert f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alertId", f.getId());
        m.put("abnormalBehavior", f.getAbnormalBehavior());
        m.put("createdAt", f.getCreatedAt());
        return m;
    }

    private Map<String, Object> toProductModerationMap(ProductModeration m) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("moderationId", m.getId());
        row.put("decision", m.getDecision());
        row.put("reason", m.getNote());
        row.put("adminId", m.getAdminId());
        row.put("adminName", userName(m.getAdminId()));
        row.put("createdAt", m.getCreatedAt());
        return row;
    }

    private BigDecimal currentPrice(Auction a) {
        return bidRepository.findMaxBidAmountByAuctionIdAndValidityStatus(a.getId(), VALID).orElse(a.getStartingPrice());
    }

    private String productInfoOfAuction(Long auctionId) {
        return auctionRepository
            .findById(auctionId)
            .flatMap(a -> productRepository.findById(a.getProductId()))
            .map(Product::getProductInformation)
            .orElse(null);
    }

    private Long sellerIdOf(Auction a) {
        return productRepository.findById(a.getProductId()).map(Product::getSellerId).orElse(null);
    }

    /** Dữ liệu seed cũ dùng ENDED cho phiên đã kết thúc. */
    private static String normalizeStatus(String status) {
        return "ENDED".equals(status) ? "FINISHED" : status;
    }

    private static boolean within(Instant t, Instant from, Instant to) {
        return t != null && !t.isBefore(from) && t.isBefore(to);
    }

    private static Map<String, Long> countBy(java.util.stream.Stream<String> values) {
        return values.filter(Objects::nonNull).collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()));
    }

    private String normalizeDecision(String decision) {
        String d = StringUtils.upperCase(StringUtils.trimToEmpty(decision), Locale.ROOT);
        if (!"APPROVE".equals(d) && !"REJECT".equals(d)) {
            throw bad("decision chỉ nhận APPROVE hoặc REJECT", "invaliddecision");
        }
        return d;
    }

    private String requireReason(String reason) {
        String clean = StringUtils.trimToNull(reason);
        if (clean == null || clean.length() < MIN_REASON_LENGTH || clean.length() > MAX_REASON_LENGTH) {
            throw bad("Lý do phải từ 5 đến 500 ký tự", "invalidreason");
        }
        return clean;
    }

    private Product findProduct(Long id) {
        return productRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm"));
    }

    private Auction findAuction(Long id) {
        return auctionRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
    }

    private Auction lockAuction(Long id) {
        return auctionRepository.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
    }

    private String userName(Long userId) {
        if (userId == null) {
            return null;
        }
        return userRepository.findById(userId).map(AuctionAdminService::displayName).orElse(null);
    }

    private static String displayName(User u) {
        if (StringUtils.isNotBlank(u.getFullName())) {
            return u.getFullName();
        }
        String name = StringUtils.trimToEmpty(
            StringUtils.defaultString(u.getFirstName()) + " " + StringUtils.defaultString(u.getLastName())
        );
        return name.isEmpty() ? u.getLogin() : name;
    }

    private User currentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
    }

    // ===================================================================== Detail helpers

    /** Tách product_information (định dạng SEL-02) thành các trường có cấu trúc. */
    private static void putProductInfo(Map<String, Object> target, Product p) {
        ProductInfoFormat.Parts parts = ProductInfoFormat.parse(p.getProductInformation());
        target.put("productName", parts.name());
        target.put("brand", parts.brand());
        target.put("manufactureYear", parts.manufactureYear());
        target.put("origin", parts.origin());
        target.put("description", parts.description());
        target.put("condition", p.getCondition());
        com.auction.system.domain.enumeration.ProductCondition.fromCode(p.getCondition()).ifPresent(c -> {
            target.put("conditionLabel", c.getLabel());
            target.put("conditionDescription", c.getDescription());
        });
    }

    /** Cấu trúc tài chính đề xuất: phiên tự động (SEL-02) hoặc phiên gần nhất gắn với sản phẩm. */
    private Map<String, Object> proposedAuction(Long productId) {
        Map<String, Object> auto = autoAuctionService.describe(productId);
        if (auto != null) {
            Map<String, Object> m = new LinkedHashMap<>(auto);
            m.put("source", "AUTO");
            return m;
        }
        return auctionRepository
            .findTopByProductIdOrderByIdDesc(productId)
            .map(a -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("auctionId", a.getId());
                m.put("auctionType", "ENGLISH");
                m.put("startingPrice", a.getStartingPrice());
                m.put("reservePrice", a.getReservePrice());
                m.put("bidIncrement", a.getBidIncrement());
                m.put(
                    "durationHours",
                    a.getStartAt() == null || a.getEndAt() == null ? null : Duration.between(a.getStartAt(), a.getEndAt()).toHours()
                );
                m.put("startMode", "SCHEDULED");
                m.put("startAt", a.getStartAt());
                m.put("status", normalizeStatus(a.getStatus()));
                m.put("source", "AUCTION");
                return m;
            })
            .orElse(null);
    }

    /** Hồ sơ uy tín người bán, tính từ dữ liệu sẵn có (phiên, đơn hàng, khiếu nại). */
    private Map<String, Object> sellerProfile(Long sellerId) {
        Map<String, Object> seller = new LinkedHashMap<>();
        if (sellerId == null) {
            return seller;
        }
        seller.put("sellerId", sellerId);
        userRepository.findById(sellerId).ifPresent(u -> {
            seller.put("fullName", displayName(u));
            seller.put("email", u.getEmail());
            seller.put("phone", u.getPhone());
            seller.put("reputation", u.getReputation());
            seller.put("sellerVerificationStatus", u.getSellerVerificationStatus());
        });
        Set<Long> productIds = productRepository
            .findAll()
            .stream()
            .filter(p -> sellerId.equals(p.getSellerId()))
            .map(Product::getId)
            .collect(Collectors.toSet());
        List<Auction> auctions = productIds.isEmpty()
            ? List.of()
            : auctionRepository
                  .findByProductIdIn(productIds)
                  .stream()
                  .filter(a -> !AutoAuctionService.isAuto(a.getStatus()))
                  .toList();
        Set<Long> auctionIds = auctions.stream().map(Auction::getId).collect(Collectors.toSet());
        List<AuctionOrder> orders = auctionOrderRepository
            .findAll()
            .stream()
            .filter(o -> auctionIds.contains(o.getAuctionId()))
            .toList();
        long completed = orders
            .stream()
            .filter(o -> "COMPLETED".equalsIgnoreCase(o.getOrderStatus()))
            .count();
        Set<Long> orderIds = orders.stream().map(AuctionOrder::getId).collect(Collectors.toSet());
        List<Complaint> complaints = complaintRepository
            .findAll()
            .stream()
            .filter(c -> auctionIds.contains(c.getAuctionId()) || orderIds.contains(c.getOrderId()))
            .toList();
        Set<Long> resolvedComplaints = complaints.isEmpty()
            ? Set.of()
            : disputeRepository
                  .findByComplaintIdInOrderByCreatedAtDescIdDesc(complaints.stream().map(Complaint::getId).toList())
                  .stream()
                  .filter(d -> StringUtils.isNotBlank(d.getResolution()))
                  .map(Dispute::getComplaintId)
                  .collect(Collectors.toSet());

        seller.put("productCount", productIds.size());
        seller.put("auctionCount", auctions.size());
        seller.put("successfulAuctions", orders.size());
        seller.put("completedOrders", completed);
        seller.put("completionRate", orders.isEmpty() ? null : Math.round((completed * 1000.0) / orders.size()) / 10.0);
        seller.put(
            "openComplaints",
            complaints
                .stream()
                .filter(c -> !resolvedComplaints.contains(c.getId()))
                .count()
        );
        return seller;
    }

    /** Các phiên khác cùng danh mục có khung thời gian chồng lấn (đang chờ duyệt / đã lên lịch / đang chạy). */
    private List<Map<String, Object>> scheduleConflicts(Auction a, Long categoryId) {
        if (a.getStartAt() == null || a.getEndAt() == null || categoryId == null) {
            return List.of();
        }
        Set<String> live = Set.of("PENDING_REVIEW", "SCHEDULED", "ACTIVE", "PAUSED");
        Set<Long> sameCategory = productRepository
            .findAll()
            .stream()
            .filter(p -> categoryId.equals(p.getCategoryId()))
            .map(Product::getId)
            .collect(Collectors.toSet());
        return auctionRepository
            .findByProductIdIn(sameCategory)
            .stream()
            .filter(o -> !o.getId().equals(a.getId()))
            .filter(o -> live.contains(normalizeStatus(o.getStatus())))
            .filter(o -> o.getStartAt() != null && o.getEndAt() != null)
            .filter(o -> o.getStartAt().isBefore(a.getEndAt()) && o.getEndAt().isAfter(a.getStartAt()))
            .map(o -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("auctionId", o.getId());
                m.put("startAt", o.getStartAt());
                m.put("endAt", o.getEndAt());
                m.put("status", normalizeStatus(o.getStatus()));
                return m;
            })
            .toList();
    }

    private static BadRequestServiceException bad(String message, String key) {
        return new BadRequestServiceException(message, ENTITY_NAME, key);
    }

    private static <T> PageResponseDTO<T> paginate(List<T> all, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        int fromIndex = safePage * safeSize;
        List<T> slice = fromIndex >= all.size() ? List.of() : all.subList(fromIndex, Math.min(fromIndex + safeSize, all.size()));
        return new PageResponseDTO<>(new ArrayList<>(slice), all.size(), safePage, safeSize);
    }

    private ProductContext loadProductContext(Collection<Product> products) {
        List<Long> ids = products.stream().map(Product::getId).toList();
        Map<Long, List<ProductImage>> imagesByProduct = ids.isEmpty()
            ? Map.of()
            : productImageRepository.findByProductIdInOrderByIdAsc(ids).stream().collect(Collectors.groupingBy(ProductImage::getProductId));
        List<Long> imageIds = imagesByProduct.values().stream().flatMap(List::stream).map(ProductImage::getId).toList();
        Map<Long, ImageAnalysis> analysisByImageId = new HashMap<>();
        if (!imageIds.isEmpty()) {
            for (ImageAnalysis a : imageAnalysisRepository.findByImageIdInOrderByAnalyzedAtDescIdDesc(imageIds)) {
                analysisByImageId.putIfAbsent(a.getImageId(), a);
            }
        }
        Map<Long, String> categoryNames = categoryRepository
            .findAll()
            .stream()
            .collect(Collectors.toMap(Category::getId, Category::getCategoryName));
        return new ProductContext(imagesByProduct, analysisByImageId, categoryNames, aiImageCheckService);
    }

    private record ProductContext(
        Map<Long, List<ProductImage>> imagesByProduct,
        Map<Long, ImageAnalysis> analysisByImageId,
        Map<Long, String> categoryNames,
        AiImageCheckService aiService
    ) {
        List<ProductImage> images(Long productId) {
            return imagesByProduct.getOrDefault(productId, List.of());
        }

        String thumbnail(Long productId) {
            List<ProductImage> list = images(productId);
            return list.isEmpty() ? null : list.get(0).getImageUrl();
        }

        String aiStatus(Long productId) {
            return aiService.computeAiCheckStatus(images(productId), analysisByImageId);
        }

        String categoryName(Long categoryId) {
            return categoryId == null ? null : categoryNames.get(categoryId);
        }
    }

    /** Ghép lý do của thao tác trên phiên từ audit_log (do bảng auction_moderation không có cột reason). */
    static final class AuditReasonMatcher {

        private AuditReasonMatcher() {}

        static String findReason(List<AuditLog> audits, AuctionModeration m) {
            String prefix = "AUCTION_" + m.getActionType() + "#" + m.getAuctionId() + ":";
            AuditLog best = null;
            long bestGap = Long.MAX_VALUE;
            for (AuditLog log : audits) {
                if (log.getAction() == null || !log.getAction().startsWith(prefix)) {
                    continue;
                }
                if (m.getAdminId() != null && !m.getAdminId().equals(log.getActorId())) {
                    continue;
                }
                if (m.getCreatedAt() == null || log.getActionTime() == null) {
                    continue;
                }
                long gap = Math.abs(Duration.between(m.getCreatedAt(), log.getActionTime()).toMillis());
                if (gap <= AUDIT_MATCH_WINDOW.toMillis() && gap < bestGap) {
                    best = log;
                    bestGap = gap;
                }
            }
            return best == null ? null : best.getAction().substring(prefix.length()).trim();
        }
    }
}
