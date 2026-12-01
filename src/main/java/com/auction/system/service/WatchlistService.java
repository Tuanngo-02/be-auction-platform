package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.domain.User;
import com.auction.system.domain.Watchlist;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.repository.WatchlistRepository;
import com.auction.system.security.SecurityUtils;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class WatchlistService {

    private static final String ENTITY_NAME = "watchlist";
    private static final Set<String> WATCHABLE_STATUSES = Set.of("SCHEDULED", "ACTIVE");

    private final WatchlistRepository watchlistRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final PublicAuctionService publicAuctionService;

    public WatchlistService(
        WatchlistRepository watchlistRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        UserRepository userRepository,
        PublicAuctionService publicAuctionService
    ) {
        this.watchlistRepository = watchlistRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.publicAuctionService = publicAuctionService;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getMyWatchlist() {
        User user = getCurrentUser();
        List<Long> auctionIds = watchlistRepository.findByUserId(user.getId()).stream().map(Watchlist::getAuctionId).distinct().toList();
        if (auctionIds.isEmpty()) {
            return List.of();
        }
        List<Auction> auctions = new ArrayList<>(auctionRepository.findAllById(auctionIds));
        auctions.sort(
            Comparator.comparingInt((Auction a) -> statusRank(a.getStatus()))
                .thenComparing(Auction::getEndAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Auction::getId, Comparator.reverseOrder())
        );
        return publicAuctionService.buildAuctionCards(auctions);
    }

    public Map<String, Object> addWatchlist(Long auctionId) {
        User user = getCurrentUser();
        Auction auction = auctionRepository
            .findById(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));

        productRepository
            .findById(auction.getProductId())
            .filter(p -> user.getId().equals(p.getSellerId()))
            .ifPresent(p -> {
                throw new BadRequestServiceException(
                    "Người bán không thể thêm phiên đấu giá của chính mình vào danh sách yêu thích",
                    ENTITY_NAME,
                    "sellercannotwatchlist"
                );
            });

        if (watchlistRepository.existsByUserIdAndAuctionId(user.getId(), auctionId)) {
            return Map.of("auctionId", auctionId, "alreadyExists", true);
        }

        String status = auction.getStatus() == null ? "" : auction.getStatus().toUpperCase(Locale.ROOT);
        if ("FINISHED".equals(status) || "ENDED".equals(status)) {
            throw new BadRequestServiceException("Không thể thêm vì phiên đấu giá đã kết thúc", ENTITY_NAME, "auctionended");
        }
        if (!WATCHABLE_STATUSES.contains(status)) {
            throw new BadRequestServiceException(
                "Chỉ có thể thêm phiên đấu giá sắp diễn ra hoặc đang diễn ra vào danh sách yêu thích",
                ENTITY_NAME,
                "auctionnotwatchable"
            );
        }

        watchlistRepository.save(new Watchlist(user.getId(), auctionId));
        return Map.of("auctionId", auctionId, "alreadyExists", false);
    }

    public void removeWatchlist(Long auctionId) {
        User user = getCurrentUser();
        watchlistRepository.deleteByUserIdAndAuctionId(user.getId(), auctionId);
    }

    private int statusRank(String status) {
        if ("ACTIVE".equalsIgnoreCase(status)) return 0;
        if ("SCHEDULED".equalsIgnoreCase(status)) return 1;
        return 2;
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
    }
}
