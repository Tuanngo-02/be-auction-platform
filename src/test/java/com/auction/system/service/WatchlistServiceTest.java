package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.auction.system.domain.Auction;
import com.auction.system.domain.Product;
import com.auction.system.domain.User;
import com.auction.system.domain.Watchlist;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.repository.WatchlistRepository;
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
class WatchlistServiceTest {

    @Mock
    private WatchlistRepository watchlistRepository;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private PublicAuctionService publicAuctionService;

    private WatchlistService watchlistService;
    private User bidder;

    @BeforeEach
    void setUp() {
        watchlistService = new WatchlistService(
            watchlistRepository,
            auctionRepository,
            productRepository,
            userRepository,
            publicAuctionService
        );
        bidder = new User();
        bidder.setId(4L);
        bidder.setLogin("bidder@auctionhub.vn");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("bidder@auctionhub.vn", "pw"));
        lenient().when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(bidder));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void addWatchlist_shouldSaveWhenScheduledOrActive() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        auction.setStatus("ACTIVE");
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(watchlistRepository.existsByUserIdAndAuctionId(4L, 1L)).thenReturn(false);

        Map<String, Object> res = watchlistService.addWatchlist(1L);

        assertThat(res.get("alreadyExists")).isEqualTo(false);
        verify(watchlistRepository).save(any(Watchlist.class));
    }

    @Test
    void addWatchlist_shouldBeIdempotentWhenAlreadyExists() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        auction.setStatus("FINISHED");
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(watchlistRepository.existsByUserIdAndAuctionId(4L, 1L)).thenReturn(true);

        Map<String, Object> res = watchlistService.addWatchlist(1L);

        assertThat(res.get("alreadyExists")).isEqualTo(true);
        verify(watchlistRepository, never()).save(any());
    }

    @Test
    void addWatchlist_shouldRejectSellerOwnAuction() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        auction.setStatus("ACTIVE");
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(4L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> watchlistService.addWatchlist(1L))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("Không thể thêm phiên đấu giá từ sản phẩm của bạn");
    }

    @Test
    void addWatchlist_shouldRejectFinishedAuctionIfNotAlreadyWatchlisted() {
        Auction auction = new Auction();
        auction.setId(2L);
        auction.setProductId(11L);
        auction.setStatus("FINISHED");
        Product product = new Product();
        product.setId(11L);
        product.setSellerId(3L);

        when(auctionRepository.findById(2L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(11L)).thenReturn(Optional.of(product));
        when(watchlistRepository.existsByUserIdAndAuctionId(4L, 2L)).thenReturn(false);

        assertThatThrownBy(() -> watchlistService.addWatchlist(2L))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("phiên đấu giá đã kết thúc");
    }

    @Test
    void getMyWatchlist_shouldKeepFinishedItems() {
        Auction finished = new Auction();
        finished.setId(2L);
        finished.setStatus("FINISHED");
        when(watchlistRepository.findByUserId(4L)).thenReturn(List.of(new Watchlist(4L, 2L)));
        when(auctionRepository.findAllById(List.of(2L))).thenReturn(List.of(finished));
        when(publicAuctionService.buildAuctionCards(List.of(finished))).thenReturn(List.of(Map.of("auctionId", 2L, "status", "FINISHED")));

        List<Map<String, Object>> result = watchlistService.getMyWatchlist();
        assertThat(result).hasSize(1);
        assertThat(result.get(0).get("status")).isEqualTo("FINISHED");
    }
}
