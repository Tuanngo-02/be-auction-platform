package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.domain.Category;
import com.auction.system.domain.Product;
import com.auction.system.domain.ProductImage;
import com.auction.system.domain.enumeration.ProductCondition;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.BidRepository;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductImageRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Thông tin công khai của một phiên đấu giá cho người tham gia (bidder / khách).
 * Không trả về giá bảo lưu; chỉ hiển thị phiên đã được duyệt.
 */
@Service
@Transactional(readOnly = true)
public class PublicAuctionService {

    private static final String VALID = "VALID";
    private static final Set<String> PUBLIC_STATUSES = Set.of("SCHEDULED", "ACTIVE", "PAUSED", "FINISHED", "ENDED", "CANCELLED");

    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final CategoryRepository categoryRepository;
    private final UserRepository userRepository;
    private final BidRepository bidRepository;

    public PublicAuctionService(
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        ProductImageRepository productImageRepository,
        CategoryRepository categoryRepository,
        UserRepository userRepository,
        BidRepository bidRepository
    ) {
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.productImageRepository = productImageRepository;
        this.categoryRepository = categoryRepository;
        this.userRepository = userRepository;
        this.bidRepository = bidRepository;
    }

    public Map<String, Object> getAuctions(String keyword, Long categoryId, String status, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));

        Specification<Auction> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(root.get("status").in(PUBLIC_STATUSES));

            if (StringUtils.isNotBlank(status)) {
                String normalized = status.trim().toUpperCase(Locale.ROOT);
                if ("FINISHED".equals(normalized) || "ENDED".equals(normalized)) {
                    predicates.add(root.get("status").in(Set.of("FINISHED", "ENDED")));
                } else {
                    predicates.add(cb.equal(root.get("status"), normalized));
                }
            }

            if (categoryId != null || StringUtils.isNotBlank(keyword)) {
                Join<Auction, Product> productJoin = root.join("product");
                if (categoryId != null) {
                    predicates.add(cb.equal(productJoin.get("categoryId"), categoryId));
                }
                if (StringUtils.isNotBlank(keyword)) {
                    String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                    predicates.add(cb.like(cb.lower(productJoin.get("productInformation")), pattern));
                }
            }

            // Truy vấn đếm tổng (kiểu Long) không được có ORDER BY
            if (query != null && Auction.class.equals(query.getResultType())) {
                // Đang diễn ra trước, rồi tạm dừng, sắp diễn ra, đã kết thúc, đã hủy
                Expression<Integer> statusRank = cb
                    .<String, Integer>selectCase(root.get("status"))
                    .when("ACTIVE", 0)
                    .when("PAUSED", 1)
                    .when("SCHEDULED", 2)
                    .when("CANCELLED", 4)
                    .otherwise(3);
                query.orderBy(cb.asc(statusRank), cb.asc(root.get("endAt")), cb.desc(root.get("id")));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<Auction> auctionPage = auctionRepository.findAll(spec, PageRequest.of(safePage, safeSize));

        List<Auction> auctions = auctionPage.getContent();
        if (auctions.isEmpty()) {
            return Map.of("content", List.of(), "totalElements", auctionPage.getTotalElements());
        }

        List<Map<String, Object>> content = buildAuctionCards(auctions);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", content);
        result.put("totalElements", auctionPage.getTotalElements());
        return result;
    }

    /** Chuyển danh sách phiên đấu giá sang thẻ tóm tắt dùng chung cho PUB-01 và BID-09. */
    public List<Map<String, Object>> buildAuctionCards(List<Auction> auctions) {
        if (auctions == null || auctions.isEmpty()) {
            return List.of();
        }
        List<Long> auctionIds = auctions.stream().map(Auction::getId).toList();
        List<Long> productIds = auctions.stream().map(Auction::getProductId).distinct().toList();

        Map<Long, Product> productsById = productRepository
            .findAllById(productIds)
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));

        List<Long> categoryIds = productsById.values().stream().map(Product::getCategoryId).filter(Objects::nonNull).distinct().toList();
        Map<Long, String> categoryNamesById = categoryIds.isEmpty()
            ? Map.of()
            : categoryRepository.findAllById(categoryIds).stream().collect(Collectors.toMap(Category::getId, Category::getCategoryName));

        Map<Long, String> firstImageByProductId = new HashMap<>();
        for (ProductImage img : productImageRepository.findByProductIdInOrderByIdAsc(productIds)) {
            firstImageByProductId.putIfAbsent(img.getProductId(), img.getImageUrl());
        }

        Map<Long, BidRepository.AuctionBidStatsProjection> bidStatsByAuction = bidRepository
            .findBidStatsByAuctionIdsAndValidityStatus(auctionIds, VALID)
            .stream()
            .collect(Collectors.toMap(BidRepository.AuctionBidStatsProjection::getAuctionId, Function.identity()));

        List<Map<String, Object>> content = new ArrayList<>();
        for (Auction a : auctions) {
            Product p = productsById.get(a.getProductId());
            ProductInfoFormat.Parts parts = p != null ? ProductInfoFormat.parse(p.getProductInformation()) : null;
            BidRepository.AuctionBidStatsProjection stats = bidStatsByAuction.get(a.getId());
            BigDecimal currentPrice = stats != null && stats.getMaxBidAmount() != null ? stats.getMaxBidAmount() : a.getStartingPrice();

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("auctionId", a.getId());
            item.put("productTitle", parts != null ? parts.name() : p != null ? p.getProductInformation() : null);
            item.put("startingPrice", a.getStartingPrice());
            item.put("currentPrice", currentPrice);
            item.put("bidIncrement", a.getBidIncrement());
            item.put("bidCount", stats != null ? stats.getBidCount() : 0L);
            item.put("status", "ENDED".equals(a.getStatus()) ? "FINISHED" : a.getStatus());
            item.put("startAt", a.getStartAt());
            item.put("endAt", a.getEndAt());
            item.put("imageUrl", firstImageByProductId.get(a.getProductId()));
            item.put("categoryName", p != null && p.getCategoryId() != null ? categoryNamesById.get(p.getCategoryId()) : null);
            item.put("sellerId", p != null ? p.getSellerId() : null);
            content.add(item);
        }
        return content;
    }

    public Map<String, Object> getAuction(Long auctionId) {
        Auction a = auctionRepository
            .findById(auctionId)
            .filter(x -> PUBLIC_STATUSES.contains(x.getStatus()))
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        Product p = productRepository
            .findById(a.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của phiên"));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", a.getId());
        data.put("status", "ENDED".equals(a.getStatus()) ? "FINISHED" : a.getStatus());
        data.put("auctionType", "ENGLISH");
        data.put("startingPrice", a.getStartingPrice());
        data.put("bidIncrement", a.getBidIncrement());
        data.put("hasReservePrice", a.getReservePrice() != null);
        BigDecimal currentPrice = bidRepository.findMaxBidAmountByAuctionIdAndValidityStatus(a.getId(), VALID).orElse(a.getStartingPrice());
        data.put("currentPrice", currentPrice);
        data.put("bidCount", bidRepository.countByAuctionIdAndValidityStatus(a.getId(), VALID));
        data.put("bidderCount", bidRepository.countDistinctBidderIdByAuctionIdAndValidityStatus(a.getId(), VALID));
        data.put("startAt", a.getStartAt());
        data.put("endAt", a.getEndAt());

        ProductInfoFormat.Parts parts = ProductInfoFormat.parse(p.getProductInformation());
        Map<String, Object> product = new LinkedHashMap<>();
        product.put("productId", p.getId());
        product.put("productName", parts.name());
        product.put("brand", parts.brand());
        product.put("manufactureYear", parts.manufactureYear());
        product.put("origin", parts.origin());
        product.put("description", parts.description());
        product.put("condition", p.getCondition());
        ProductCondition.fromCode(p.getCondition()).ifPresent(c -> product.put("conditionLabel", c.getLabel()));
        product.put(
            "categoryName",
            p.getCategoryId() == null ? null : categoryRepository.findById(p.getCategoryId()).map(Category::getCategoryName).orElse(null)
        );
        product.put(
            "images",
            productImageRepository
                .findByProductIdOrderByIdAsc(p.getId())
                .stream()
                .map(i -> Map.<String, Object>of("imageId", i.getId(), "imageUrl", i.getImageUrl()))
                .toList()
        );
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("sellerId", p.getSellerId());
        userRepository.findById(p.getSellerId()).ifPresent(u -> {
            seller.put("fullName", StringUtils.defaultIfBlank(u.getFullName(), u.getLogin()));
            seller.put("sellerVerificationStatus", u.getSellerVerificationStatus());
            seller.put("reputation", u.getReputation());
        });
        product.put("seller", seller);
        data.put("product", product);
        return data;
    }

    public List<Map<String, Object>> getPublicBids(Long auctionId) {
        Auction a = auctionRepository.findById(auctionId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        if (!PUBLIC_STATUSES.contains(a.getStatus())) {
            throw new ResourceNotFoundException("Không tìm thấy phiên đấu giá");
        }
        // Endpoint công khai: không lộ id thật của người đặt giá. Chỉ trả bidderId cho lượt của chính người gọi
        // (FE dùng để đánh dấu "Chính bạn"/đang dẫn đầu); người khác chỉ thấy bí danh.
        Long currentUserId = SecurityUtils.getCurrentUserLogin()
            .flatMap(userRepository::findOneByLogin)
            .map(com.auction.system.domain.User::getId)
            .orElse(null);
        return bidRepository
            .findByAuctionIdOrderByPlacedAtDescIdDesc(auctionId, PageRequest.of(0, 50))
            .getContent()
            .stream()
            .map(b -> {
                boolean isMe = currentUserId != null && currentUserId.equals(b.getBidderId());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("bidId", b.getId());
                row.put("bidderId", isMe ? b.getBidderId() : null);
                row.put("bidderAlias", SellerAuctionService.formatBidderAlias(b.getBidderId()));
                row.put("isMe", isMe);
                row.put("bidAmount", b.getBidAmount());
                row.put("placedAt", b.getPlacedAt());
                row.put("status", b.getValidityStatus());
                return row;
            })
            .toList();
    }
}
