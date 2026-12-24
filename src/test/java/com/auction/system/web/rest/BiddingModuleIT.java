package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@AutoConfigureMockMvc
class BiddingModuleIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthorityRepository authorityRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AuctionRepository auctionRepository;

    @Autowired
    private WalletRepository walletRepository;

    @Autowired
    private AuctionParticipationRepository participationRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private AuctionResultRepository auctionResultRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @Transactional
    void testFullBiddingRestLifecycle() throws Exception {
        Authority bidderRole = authorityRepository.findById(AuthoritiesConstants.BIDDER).orElseGet(() -> {
            Authority a = new Authority();
            a.setName(AuthoritiesConstants.BIDDER);
            return authorityRepository.save(a);
        });
        Authority sellerRole = authorityRepository.findById(AuthoritiesConstants.SELLER).orElseGet(() -> {
            Authority a = new Authority();
            a.setName(AuthoritiesConstants.SELLER);
            return authorityRepository.save(a);
        });

        User seller = new User();
        seller.setLogin("bidding_seller_it");
        seller.setEmail("bidding.seller@auctionhub.vn");
        seller.setPassword(passwordEncoder.encode("Password123!"));
        seller.setActivated(true);
        seller.setAuthorities(Set.of(sellerRole));
        seller = userRepository.saveAndFlush(seller);

        User bidder = new User();
        bidder.setLogin("bidding_bidder_it");
        bidder.setEmail("bidding.bidder@auctionhub.vn");
        bidder.setPassword(passwordEncoder.encode("Password123!"));
        bidder.setActivated(true);
        bidder.setAuthorities(Set.of(bidderRole));
        bidder = userRepository.saveAndFlush(bidder);

        Wallet wallet = new Wallet();
        wallet.setUserId(bidder.getId());
        wallet.setCoinBalance(new BigDecimal("10000000"));
        walletRepository.saveAndFlush(wallet);

        Category category = new Category();
        category.setCategoryName("Bidding Test Category");
        category = categoryRepository.saveAndFlush(category);

        Product product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(category.getId());
        product.setProductInformation("Đồng hồ Bidding IT\nThương hiệu: Rolex | Năm sản xuất: 2022 | Xuất xứ: Thụy Sĩ\n---\nMô tả dài");
        product.setApprovalStatus("APPROVED");
        product = productRepository.saveAndFlush(product);

        Auction auction = new Auction();
        auction.setProductId(product.getId());
        auction.setStartingPrice(new BigDecimal("5000000"));
        auction.setBidIncrement(new BigDecimal("200000"));
        auction.setStartAt(Instant.now().minus(1, ChronoUnit.HOURS));
        auction.setEndAt(Instant.now().plus(2, ChronoUnit.HOURS));
        auction.setStatus("ACTIVE");
        auction = auctionRepository.saveAndFlush(auction);

        // 0. Register without accepting the auction rules is rejected
        for (String body : List.of("{}", "{\"agreedToTerms\": false}")) {
            mockMvc
                .perform(
                    post("/api/auctions/{id}/register", auction.getId())
                        .with(user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("error.termsnotaccepted"));
        }

        // 1. Register for auction (#22)
        mockMvc
            .perform(
                post("/api/auctions/{id}/register", auction.getId())
                    .with(user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"agreedToTerms\": true}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.eligibilityStatus").value("PENDING_DEPOSIT"));

        // 2. Confirm deposit (#24)
        mockMvc
            .perform(
                post("/api/auctions/{id}/deposit", auction.getId())
                    .with(user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\": 500000}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("LOCKED"))
            .andExpect(jsonPath("$.data.amount").value(500000));

        Wallet updatedWallet = walletRepository.findByUserId(bidder.getId()).orElseThrow();
        assertThat(updatedWallet.getCoinBalance()).isEqualByComparingTo("9500000");

        // 3. Get my participated auctions (#25)
        mockMvc
            .perform(get("/api/me/auctions/participated").with(user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].auctionId").value(auction.getId()))
            .andExpect(jsonPath("$.data.items[0].productTitle").value("Đồng hồ Bidding IT"))
            .andExpect(jsonPath("$.data.items[0].auctionStatus").value("ACTIVE"))
            .andExpect(jsonPath("$.data.items[0].currentPrice").value(5000000))
            .andExpect(jsonPath("$.data.items[0].bidCount").value(0))
            .andExpect(jsonPath("$.data.items[0].endAt").exists())
            .andExpect(jsonPath("$.data.items[0].depositStatus").value("LOCKED"))
            .andExpect(jsonPath("$.data.items[0].eligibilityStatus").value("ELIGIBLE"));

        assertThat(
            participationRepository.findByAuctionIdAndBidderId(auction.getId(), bidder.getId()).orElseThrow().getTermsAcceptedAt()
        ).isNotNull();

        // 4. Once the deposit is locked the bidder cannot cancel and the deposit stays locked (#23)
        mockMvc
            .perform(
                post("/api/auctions/{id}/cancel-registration", auction.getId()).with(
                    user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER)
                )
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.depositlocked"));

        Wallet unchangedWallet = walletRepository.findByUserId(bidder.getId()).orElseThrow();
        assertThat(unchangedWallet.getCoinBalance()).isEqualByComparingTo("9500000");

        // 5. Bid, then check bid history & results (#26, #27, #28)
        Bid bid = new Bid();
        bid.setAuctionId(auction.getId());
        bid.setBidderId(bidder.getId());
        bid.setBidAmount(new BigDecimal("5200000"));
        bid.setValidityStatus("VALID");
        bidRepository.saveAndFlush(bid);

        AuctionResult result = new AuctionResult();
        result.setAuctionId(auction.getId());
        result.setWinningBidId(bid.getId());
        auctionResultRepository.saveAndFlush(result);

        mockMvc
            .perform(get("/api/me/bids").with(user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].bidAmount").value(5200000));

        mockMvc
            .perform(
                get("/api/auctions/{id}/my-bids", auction.getId()).with(
                    user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER)
                )
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].bidAmount").value(5200000));

        mockMvc
            .perform(get("/api/me/auction-results").with(user(bidder.getLogin()).authorities(() -> AuthoritiesConstants.BIDDER)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].isWinner").value(true))
            .andExpect(jsonPath("$.data[0].winningBidAmount").value(5200000));

        // 6. Public GET /api/auctions with status filter & keyword (#19)
        mockMvc
            .perform(get("/api/auctions").param("status", "ACTIVE").param("keyword", "Bidding"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.content[0].auctionId").value(auction.getId()))
            .andExpect(jsonPath("$.data.content[0].status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.totalElements").value(1));
    }
}
