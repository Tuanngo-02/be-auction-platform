package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.*;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class SellerAuctionService {

    private static final String ENTITY_NAME = "auction";
    private static final String STATUS_DRAFT = "DRAFT";
    private static final String STATUS_PENDING_REVIEW = "PENDING_REVIEW";
    private static final String STATUS_REJECTED = "REJECTED";
    private static final String STATUS_FINISHED = "FINISHED";
    private static final String STATUS_ENDED = "ENDED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final String PRODUCT_APPROVED = "APPROVED";
    private static final String VALID_BID_STATUS = "VALID";

    private static final Set<String> EDITABLE_STATUSES = Set.of(STATUS_DRAFT, STATUS_REJECTED);
    private static final Set<String> TERMINAL_STATUSES = Set.of(STATUS_FINISHED, STATUS_ENDED, STATUS_CANCELLED, STATUS_REJECTED);
    private static final Set<String> RELISTABLE_STATUSES = Set.of(STATUS_FINISHED, STATUS_ENDED, STATUS_CANCELLED);
    private static final Set<String> FINISHED_STATUSES = Set.of(STATUS_FINISHED, STATUS_ENDED);

    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductImageRepository productImageRepository;
    private final AuctionModerationRepository auctionModerationRepository;
    private final AuctionParticipationRepository auctionParticipationRepository;
    private final BidRepository bidRepository;
    private final DepositRepository depositRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final UserRepository userRepository;

    public SellerAuctionService(
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        CategoryRepository categoryRepository,
        ProductImageRepository productImageRepository,
        AuctionModerationRepository auctionModerationRepository,
        AuctionParticipationRepository auctionParticipationRepository,
        BidRepository bidRepository,
        DepositRepository depositRepository,
        AuctionResultRepository auctionResultRepository,
        AuctionOrderRepository auctionOrderRepository,
        UserRepository userRepository
    ) {
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.productImageRepository = productImageRepository;
        this.auctionModerationRepository = auctionModerationRepository;
        this.auctionParticipationRepository = auctionParticipationRepository;
        this.bidRepository = bidRepository;
        this.depositRepository = depositRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public PageResponseDTO<SellerAuctionListItemDTO> listMyAuctions(String status, String keyword, int page, int size) {
        User seller = getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        Pageable pageable = PageRequest.of(
            safePage,
            safeSize,
            Sort.by(Sort.Direction.DESC, "startAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );

        Specification<Auction> spec = (root, query, cb) -> {
            Join<Auction, Product> productJoin = root.join("product");
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(productJoin.get("sellerId"), seller.getId()));
            if (StringUtils.isNotBlank(status)) {
                String normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
                predicates.add(cb.equal(cb.upper(root.<String>get("status")), normalizedStatus));
            }
            if (StringUtils.isNotBlank(keyword)) {
                String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.like(cb.lower(productJoin.<String>get("productInformation")), pattern));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<Auction> auctionPage = auctionRepository.findAll(spec, pageable);
        List<Auction> auctions = auctionPage.getContent();
        if (auctions.isEmpty()) {
            return new PageResponseDTO<>(List.of(), auctionPage.getTotalElements(), safePage, safeSize);
        }

        List<Long> auctionIds = auctions.stream().map(Auction::getId).toList();
        Set<Long> productIds = auctions.stream().map(Auction::getProductId).collect(Collectors.toSet());

        Map<Long, Product> productById = productRepository
            .findAllById(productIds)
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));

        Map<Long, String> thumbnailByProductId = new HashMap<>();
        for (ProductImage image : productImageRepository.findByProductIdInOrderByIdAsc(productIds)) {
            thumbnailByProductId.putIfAbsent(image.getProductId(), image.getImageUrl());
        }

        Map<Long, BidRepository.AuctionBidStatsProjection> statsByAuctionId = bidRepository
            .findBidStatsByAuctionIdsAndValidityStatus(auctionIds, VALID_BID_STATUS)
            .stream()
            .collect(Collectors.toMap(BidRepository.AuctionBidStatsProjection::getAuctionId, Function.identity()));

        Set<Long> relistableProductIds = findRelistableProductIds(productById.values());

        List<SellerAuctionListItemDTO> items = auctions
            .stream()
            .map(auction -> {
                Product product = productById.get(auction.getProductId());
                BidRepository.AuctionBidStatsProjection stats = statsByAuctionId.get(auction.getId());

                SellerAuctionListItemDTO dto = new SellerAuctionListItemDTO();
                dto.setAuctionId(auction.getId());
                dto.setProductId(auction.getProductId());
                dto.setProductInformation(product != null ? product.getProductInformation() : null);
                dto.setThumbnailUrl(thumbnailByProductId.get(auction.getProductId()));
                dto.setStartingPrice(auction.getStartingPrice());
                dto.setReservePrice(auction.getReservePrice());
                dto.setBidIncrement(auction.getBidIncrement());
                dto.setStartAt(auction.getStartAt());
                dto.setEndAt(auction.getEndAt());
                dto.setStatus(auction.getStatus());
                dto.setCurrentPrice(
                    stats != null && stats.getMaxBidAmount() != null ? stats.getMaxBidAmount() : auction.getStartingPrice()
                );
                dto.setBidCount(stats != null ? stats.getBidCount() : 0L);
                dto.setCanRelist(canRelist(auction, relistableProductIds));
                return dto;
            })
            .toList();

        return new PageResponseDTO<>(items, auctionPage.getTotalElements(), safePage, safeSize);
    }

    public SellerAuctionStatusDTO createAuction(SellerAuctionCreateRequestDTO req) {
        User seller = getCurrentUser();
        if (req.getProductId() == null) {
            throw new BadRequestServiceException("Thiếu mã sản phẩm", ENTITY_NAME, "productrequired");
        }

        Product product = productRepository
            .findById(req.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm"));
        if (!product.getSellerId().equals(seller.getId())) {
            throw new AccessDeniedException("Bạn không có quyền tạo phiên đấu giá cho sản phẩm này");
        }

        validatePricingAndSchedule(req.getStartingPrice(), req.getReservePrice(), req.getBidIncrement(), req.getStartAt(), req.getEndAt());

        assertProductNotSold(product.getId());
        if (auctionRepository.existsByProductIdAndStatusNotIn(product.getId(), TERMINAL_STATUSES)) {
            throw new BadRequestServiceException("Sản phẩm đã có một phiên đấu giá chưa kết thúc", ENTITY_NAME, "activeauctionexists");
        }

        boolean submitForReview = Boolean.TRUE.equals(req.getSubmitForReview());
        String initialStatus;
        if (submitForReview) {
            if (!PRODUCT_APPROVED.equalsIgnoreCase(product.getApprovalStatus())) {
                throw new BadRequestServiceException(
                    "Chỉ có thể gửi duyệt phiên đấu giá khi sản phẩm đã được phê duyệt",
                    ENTITY_NAME,
                    "productnotapproved"
                );
            }
            initialStatus = STATUS_PENDING_REVIEW;
        } else {
            initialStatus = STATUS_DRAFT;
        }

        Auction auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(req.getStartingPrice());
        auction.setReservePrice(req.getReservePrice());
        auction.setBidIncrement(req.getBidIncrement());
        auction.setStartAt(req.getStartAt());
        auction.setEndAt(req.getEndAt());
        auction.setStatus(initialStatus);

        Auction saved = auctionRepository.save(auction);
        return new SellerAuctionStatusDTO(saved.getId(), saved.getStatus());
    }

    @Transactional(readOnly = true)
    public SellerAuctionDetailDTO getAuctionDetail(Long auctionId) {
        User seller = getCurrentUser();
        OwnedAuction owned = getOwnedAuction(auctionId, seller.getId());
        Auction auction = owned.auction();
        Product product = owned.product();

        String categoryName = categoryRepository.findById(product.getCategoryId()).map(Category::getCategoryName).orElse(null);
        List<SellerAuctionProductImageDTO> imageDTOs = productImageRepository
            .findByProductIdOrderByIdAsc(product.getId())
            .stream()
            .map(img -> new SellerAuctionProductImageDTO(img.getId(), img.getImageUrl()))
            .toList();

        SellerAuctionProductDTO productDTO = new SellerAuctionProductDTO();
        productDTO.setProductId(product.getId());
        productDTO.setProductInformation(product.getProductInformation());
        productDTO.setCategoryName(categoryName);
        productDTO.setCondition(product.getCondition());
        productDTO.setApprovalStatus(product.getApprovalStatus());
        productDTO.setImages(imageDTOs);
        ProductInfoFormat.Parts parts = ProductInfoFormat.parse(product.getProductInformation());
        productDTO.setProductName(parts.name());
        productDTO.setBrand(parts.brand());
        productDTO.setManufactureYear(parts.manufactureYear());
        productDTO.setOrigin(parts.origin());
        productDTO.setDescription(parts.description());
        com.auction.system.domain.enumeration.ProductCondition.fromCode(product.getCondition()).ifPresent(c ->
            productDTO.setConditionLabel(c.getLabel())
        );
        productDTO.setSellerId(seller.getId());
        productDTO.setSellerName(StringUtils.defaultIfBlank(seller.getFullName(), seller.getLogin()));
        productDTO.setSellerVerificationStatus(seller.getSellerVerificationStatus());
        productDTO.setSellerReputation(seller.getReputation());

        AuctionModerationDTO latestModeration = auctionModerationRepository
            .findTopByAuctionIdOrderByCreatedAtDescIdDesc(auctionId)
            .map(mod -> new AuctionModerationDTO(mod.getActionType(), mod.getAdminId(), mod.getCreatedAt(), null))
            .orElse(null);

        BigDecimal currentPrice = bidRepository
            .findMaxBidAmountByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS)
            .orElse(auction.getStartingPrice());
        long bidCount = bidRepository.countByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS);

        SellerAuctionDetailDTO dto = new SellerAuctionDetailDTO();
        dto.setAuctionId(auction.getId());
        dto.setStatus(auction.getStatus());
        dto.setStartingPrice(auction.getStartingPrice());
        dto.setReservePrice(auction.getReservePrice());
        dto.setBidIncrement(auction.getBidIncrement());
        dto.setStartAt(auction.getStartAt());
        dto.setEndAt(auction.getEndAt());
        dto.setCurrentPrice(currentPrice);
        dto.setBidCount(bidCount);
        dto.setProduct(productDTO);
        dto.setLatestModeration(latestModeration);
        dto.setCanEdit(canEdit(auction));
        dto.setCanSubmit(canSubmit(auction, product));
        dto.setCanDelete(canDelete(auction));
        dto.setCanRelist(canRelist(auction, findRelistableProductIds(List.of(product))));
        return dto;
    }

    public SellerAuctionStatusDTO updateAuction(Long auctionId, SellerAuctionUpdateRequestDTO req) {
        User seller = getCurrentUser();
        OwnedAuction owned = getOwnedAuction(auctionId, seller.getId());
        Auction auction = owned.auction();

        if (!canEdit(auction)) {
            throw new BadRequestServiceException(
                "Không thể chỉnh sửa phiên đấu giá ở trạng thái hiện tại hoặc đã có người tham gia",
                ENTITY_NAME,
                "auctionnoteditable"
            );
        }

        validatePricingAndSchedule(req.getStartingPrice(), req.getReservePrice(), req.getBidIncrement(), req.getStartAt(), req.getEndAt());

        if (STATUS_REJECTED.equalsIgnoreCase(auction.getStatus())) {
            assertProductNotSold(auction.getProductId());
            if (auctionRepository.existsByProductIdAndIdNotAndStatusNotIn(auction.getProductId(), auction.getId(), TERMINAL_STATUSES)) {
                throw new BadRequestServiceException(
                    "Sản phẩm đã có một phiên đấu giá chưa kết thúc khác",
                    ENTITY_NAME,
                    "activeauctionexists"
                );
            }
            auction.setStatus(STATUS_DRAFT);
        }

        auction.setStartingPrice(req.getStartingPrice());
        auction.setReservePrice(req.getReservePrice());
        auction.setBidIncrement(req.getBidIncrement());
        auction.setStartAt(req.getStartAt());
        auction.setEndAt(req.getEndAt());

        Auction saved = auctionRepository.save(auction);
        return new SellerAuctionStatusDTO(saved.getId(), saved.getStatus());
    }

    public SellerAuctionStatusDTO submitAuction(Long auctionId) {
        User seller = getCurrentUser();
        OwnedAuction owned = getOwnedAuction(auctionId, seller.getId());
        Auction auction = owned.auction();
        Product product = owned.product();

        if (!EDITABLE_STATUSES.contains(normalizeStatus(auction.getStatus()))) {
            throw new BadRequestServiceException(
                "Chỉ có thể gửi duyệt phiên đấu giá ở trạng thái DRAFT hoặc REJECTED",
                ENTITY_NAME,
                "auctionnotsubmittable"
            );
        }
        if (!PRODUCT_APPROVED.equalsIgnoreCase(product.getApprovalStatus())) {
            throw new BadRequestServiceException(
                "Sản phẩm phải ở trạng thái APPROVED trước khi gửi duyệt phiên đấu giá",
                ENTITY_NAME,
                "productnotapproved"
            );
        }
        assertProductNotSold(product.getId());
        if (
            STATUS_REJECTED.equalsIgnoreCase(auction.getStatus()) &&
            auctionRepository.existsByProductIdAndIdNotAndStatusNotIn(auction.getProductId(), auction.getId(), TERMINAL_STATUSES)
        ) {
            throw new BadRequestServiceException("Sản phẩm đã có một phiên đấu giá chưa kết thúc khác", ENTITY_NAME, "activeauctionexists");
        }

        auction.setStatus(STATUS_PENDING_REVIEW);
        Auction saved = auctionRepository.save(auction);
        return new SellerAuctionStatusDTO(saved.getId(), saved.getStatus());
    }

    public void deleteAuction(Long auctionId) {
        User seller = getCurrentUser();
        OwnedAuction owned = getOwnedAuction(auctionId, seller.getId());
        Auction auction = owned.auction();

        if (!canDelete(auction)) {
            throw new BadRequestServiceException(
                "Chỉ có thể xóa phiên đấu giá ở trạng thái DRAFT và chưa phát sinh dữ liệu liên quan",
                ENTITY_NAME,
                "auctionnotdeletable"
            );
        }

        auctionModerationRepository.deleteByAuctionId(auction.getId());
        auctionModerationRepository.flush();
        auctionRepository.delete(auction);
    }

    @Transactional(readOnly = true)
    public SellerAuctionResultDTO getAuctionResult(Long auctionId) {
        User seller = getCurrentUser();
        OwnedAuction owned = getOwnedAuction(auctionId, seller.getId());
        Auction auction = owned.auction();

        long totalBids = bidRepository.countByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS);
        long totalBidders = bidRepository.countDistinctBidderIdByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS);

        SellerAuctionResultDTO dto = new SellerAuctionResultDTO();
        dto.setAuctionId(auction.getId());
        dto.setStatus(auction.getStatus());
        dto.setTotalBids(totalBids);
        dto.setTotalBidders(totalBidders);
        dto.setEndAt(auction.getEndAt());
        dto.setHasWinner(false);

        if (!FINISHED_STATUSES.contains(normalizeStatus(auction.getStatus()))) {
            return dto;
        }

        Optional<AuctionResult> resultOpt = auctionResultRepository.findById(auctionId);
        if (resultOpt.isPresent() && resultOpt.orElseThrow().getWinningBidId() != null) {
            Optional<Bid> winningBidOpt = bidRepository.findById(resultOpt.orElseThrow().getWinningBidId());
            if (winningBidOpt.isPresent()) {
                Bid winningBid = winningBidOpt.orElseThrow();
                dto.setHasWinner(true);
                dto.setWinningBidId(winningBid.getId());
                dto.setWinningPrice(winningBid.getBidAmount());
                dto.setWinnerAlias(formatBidderAlias(winningBid.getBidderId()));
            }
        }

        auctionOrderRepository.findByAuctionId(auctionId).ifPresent(order -> {
            dto.setOrderId(order.getId());
            dto.setOrderStatus(order.getOrderStatus());
        });

        return dto;
    }

    @Transactional(readOnly = true)
    public AuctionBidListResponseDTO getAuctionBids(Long auctionId, int page, int size) {
        Auction auction = auctionRepository
            .findById(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của phiên đấu giá"));

        boolean isAdmin = SecurityUtils.hasCurrentUserAnyOfAuthorities(
            AuthoritiesConstants.AUCTION_ADMIN,
            AuthoritiesConstants.SUPER_ADMIN
        );
        if (!isAdmin) {
            User currentUser = getCurrentUser();
            if (!product.getSellerId().equals(currentUser.getId())) {
                throw new AccessDeniedException("Bạn không có quyền xem lịch sử đặt giá của phiên đấu giá này");
            }
        }

        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        Page<Bid> bidPage = bidRepository.findByAuctionIdOrderByPlacedAtDescIdDesc(auctionId, PageRequest.of(safePage, safeSize));

        List<AuctionBidItemDTO> items = bidPage
            .getContent()
            .stream()
            .map(bid ->
                new AuctionBidItemDTO(
                    bid.getId(),
                    formatBidderAlias(bid.getBidderId()),
                    bid.getBidAmount(),
                    bid.getPlacedAt(),
                    bid.getValidityStatus()
                )
            )
            .toList();

        BigDecimal currentPrice = bidRepository
            .findMaxBidAmountByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS)
            .orElse(auction.getStartingPrice());
        long bidCount = bidRepository.countByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS);
        long bidderCount = bidRepository.countDistinctBidderIdByAuctionIdAndValidityStatus(auctionId, VALID_BID_STATUS);

        AuctionBidSummaryDTO summary = new AuctionBidSummaryDTO(currentPrice, bidCount, bidderCount);
        return new AuctionBidListResponseDTO(items, bidPage.getTotalElements(), safePage, safeSize, summary);
    }

    public static String formatBidderAlias(Long bidderId) {
        if (bidderId == null) {
            return "Bidder***00";
        }
        int lastTwoDigits = Math.floorMod(bidderId, 100);
        return "Bidder***%02d".formatted(lastTwoDigits);
    }

    private boolean canEdit(Auction auction) {
        if (!EDITABLE_STATUSES.contains(normalizeStatus(auction.getStatus()))) {
            return false;
        }
        Long auctionId = auction.getId();
        return (
            !bidRepository.existsByAuctionId(auctionId) &&
            !auctionParticipationRepository.existsByAuctionId(auctionId) &&
            !depositRepository.existsByAuctionId(auctionId)
        );
    }

    private boolean canSubmit(Auction auction, Product product) {
        return (
            EDITABLE_STATUSES.contains(normalizeStatus(auction.getStatus())) &&
            PRODUCT_APPROVED.equalsIgnoreCase(product.getApprovalStatus())
        );
    }

    /** Sản phẩm đã có đơn hàng (đã có người thắng) thì không được mở phiên khác, tránh bán một món hai lần. */
    private void assertProductNotSold(Long productId) {
        if (!auctionOrderRepository.findProductIdsWithOrder(List.of(productId)).isEmpty()) {
            throw new BadRequestServiceException(
                "Sản phẩm đã có đơn hàng nên không thể tạo phiên đấu giá mới",
                ENTITY_NAME,
                "productalreadysold"
            );
        }
    }

    /** Sản phẩm đã duyệt, chưa có đơn hàng và không có phiên nào chưa kết thúc. */
    private Set<Long> findRelistableProductIds(Collection<Product> products) {
        Set<Long> productIds = products
            .stream()
            .filter(p -> PRODUCT_APPROVED.equalsIgnoreCase(p.getApprovalStatus()))
            .map(Product::getId)
            .collect(Collectors.toCollection(HashSet::new));
        if (productIds.isEmpty()) {
            return productIds;
        }
        Set<Long> blocked = new HashSet<>(auctionOrderRepository.findProductIdsWithOrder(productIds));
        auctionRepository
            .findByProductIdIn(productIds)
            .stream()
            .filter(a -> !TERMINAL_STATUSES.contains(a.getStatus()))
            .forEach(a -> blocked.add(a.getProductId()));
        productIds.removeAll(blocked);
        return productIds;
    }

    private boolean canRelist(Auction auction, Set<Long> relistableProductIds) {
        return RELISTABLE_STATUSES.contains(normalizeStatus(auction.getStatus())) && relistableProductIds.contains(auction.getProductId());
    }

    private boolean canDelete(Auction auction) {
        if (!STATUS_DRAFT.equalsIgnoreCase(auction.getStatus()) && !AutoAuctionService.isAuto(auction.getStatus())) {
            return false;
        }
        Long auctionId = auction.getId();
        return (
            !auctionParticipationRepository.existsByAuctionId(auctionId) &&
            !depositRepository.existsByAuctionId(auctionId) &&
            !bidRepository.existsByAuctionId(auctionId) &&
            !auctionResultRepository.existsById(auctionId) &&
            !auctionOrderRepository.existsByAuctionId(auctionId)
        );
    }

    private void validatePricingAndSchedule(
        BigDecimal startingPrice,
        BigDecimal reservePrice,
        BigDecimal bidIncrement,
        Instant startAt,
        Instant endAt
    ) {
        if (startingPrice == null || startingPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestServiceException("Giá khởi điểm phải lớn hơn 0", ENTITY_NAME, "invalidstartingprice");
        }
        if (bidIncrement == null || bidIncrement.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestServiceException("Bước giá phải lớn hơn 0", ENTITY_NAME, "invalidbidincrement");
        }
        if (reservePrice != null && reservePrice.compareTo(startingPrice) < 0) {
            throw new BadRequestServiceException("Giá sàn phải lớn hơn hoặc bằng giá khởi điểm", ENTITY_NAME, "invalidreserveprice");
        }
        if (startAt == null || endAt == null) {
            throw new BadRequestServiceException("Thời gian bắt đầu và kết thúc không được để trống", ENTITY_NAME, "invalidschedule");
        }
        if (!startAt.isAfter(Instant.now())) {
            throw new BadRequestServiceException("Thời gian bắt đầu phải ở tương lai", ENTITY_NAME, "startatmustbeinfuture");
        }
        if (!startAt.isBefore(endAt)) {
            throw new BadRequestServiceException("Thời gian bắt đầu phải nhỏ hơn thời gian kết thúc", ENTITY_NAME, "invalidtimerange");
        }
    }

    private OwnedAuction getOwnedAuction(Long auctionId, Long sellerId) {
        Auction auction = auctionRepository
            .findById(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của phiên đấu giá"));
        if (!product.getSellerId().equals(sellerId)) {
            throw new AccessDeniedException("Bạn không có quyền thao tác trên phiên đấu giá này");
        }
        return new OwnedAuction(auction, product);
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

    private record OwnedAuction(Auction auction, Product product) {}
}
