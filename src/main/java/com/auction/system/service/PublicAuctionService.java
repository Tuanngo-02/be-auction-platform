package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.domain.Category;
import com.auction.system.domain.Product;
import com.auction.system.domain.enumeration.ProductCondition;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.BidRepository;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductImageRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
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
}
