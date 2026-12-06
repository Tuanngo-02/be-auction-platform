package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.domain.Auction;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.PopularityRepository;
import com.auction.system.repository.PopularityRepository.HotAuctionScore;
import com.auction.system.service.PopularityConfigService.PopularityConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

@ExtendWith(MockitoExtension.class)
class PopularityServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");

    @Mock
    private PopularityRepository popularityRepository;

    @Mock
    private PopularityConfigService configService;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private PublicAuctionService publicAuctionService;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RBucket<Object> bucket;

    private PopularityService service;

    @BeforeEach
    void setUp() {
        service = new PopularityService(popularityRepository, configService, auctionRepository, publicAuctionService, redissonClient);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        lenient()
            .when(configService.getConfig())
            .thenReturn(new PopularityConfig(1, 1, 4, 10));
        lenient()
            .when(redissonClient.getBucket(anyString(), eq(StringCodec.INSTANCE)))
            .thenReturn(bucket);
        // Thẻ phiên giả: chỉ chứa auctionId, giữ nguyên thứ tự đầu vào.
        lenient()
            .when(publicAuctionService.buildAuctionCards(anyList()))
            .thenAnswer(inv -> {
                List<Auction> auctions = inv.getArgument(0);
                List<Map<String, Object>> cards = new ArrayList<>();
                for (Auction a : auctions) {
                    Map<String, Object> card = new LinkedHashMap<>();
                    card.put("auctionId", a.getId());
                    cards.add(card);
                }
                return cards;
            });
    }

    private static Auction auction(long id, String status, Instant endAt) {
        Auction a = new Auction();
        a.setId(id);
        a.setStatus(status);
        a.setEndAt(endAt);
        return a;
    }

    private static List<Object> ids(List<Map<String, Object>> cards) {
        return cards
            .stream()
            .map(c -> c.get("auctionId"))
            .toList();
    }

    @Test
    void emptyCacheComputesAndWritesCache() {
        when(bucket.get()).thenReturn(null);
        when(popularityRepository.findActiveCategoryIds(NOW)).thenReturn(List.of(7L));
        when(popularityRepository.findHotAuctions(NOW, 1, 1, 4, 7L, PopularityConfigService.MAX_TOP_SIZE)).thenReturn(
            List.of(new HotAuctionScore(2L, 7L, 5, 0, 1, 1), new HotAuctionScore(4L, 7L, 4, 0.25, 0.75, 0.75))
        );
        when(auctionRepository.findAllById(List.of(2L, 4L))).thenReturn(
            List.of(auction(4, "ACTIVE", NOW.plusSeconds(60)), auction(2, "ACTIVE", NOW.plusSeconds(30)))
        );

        List<Map<String, Object>> result = service.getHotAuctions(7L, null);

        assertThat(ids(result)).containsExactly(2L, 4L);
        assertThat(result.get(0)).containsEntry("rank", 1).containsEntry("hotScore", 5.0);
        assertThat(result.get(1)).containsEntry("rank", 2).containsEntry("hotScore", 4.0);
        verify(redissonClient, times(2)).getBucket("popularity:hot:category:7", StringCodec.INSTANCE); // đọc rồi ghi
        verify(bucket).set("2:5.0,4:4.0", Duration.ofMinutes(10));
    }

    @Test
    void unknownCategoryReturnsEmptyWithoutComputingOrCaching() {
        when(bucket.get()).thenReturn(null);
        when(popularityRepository.findActiveCategoryIds(NOW)).thenReturn(List.of(7L));

        assertThat(service.getHotAuctions(999L, null)).isEmpty();

        verify(popularityRepository, never()).findHotAuctions(any(), anyDouble(), anyDouble(), anyDouble(), any(), anyInt());
        verify(bucket, never()).set(any(), any(Duration.class));
    }

    @Test
    void cachedListKeepsOrderAndSkipsExpiredOrInactiveAuctions() {
        when(bucket.get()).thenReturn("5:6.0,1:5.0,3:4.0,9:3.0,8:2.0");
        when(auctionRepository.findAllById(List.of(5L, 1L, 3L, 9L, 8L))).thenReturn(
            List.of(
                auction(1, "ACTIVE", NOW.minusSeconds(1)), // vừa hết giờ
                auction(3, "ACTIVE", NOW.plusSeconds(600)),
                auction(5, "ACTIVE", NOW.plusSeconds(60)),
                auction(8, "ACTIVE", NOW.plusSeconds(900)),
                auction(9, "FINISHED", NOW.plusSeconds(60)) // không còn ACTIVE
            )
        );

        List<Map<String, Object>> result = service.getHotAuctions(null, 10);

        assertThat(ids(result)).containsExactly(5L, 3L, 8L);
        assertThat(result)
            .extracting(c -> c.get("rank"))
            .containsExactly(1, 2, 3);
        verify(popularityRepository, never()).findHotAuctions(any(), anyDouble(), anyDouble(), anyDouble(), any(), anyInt());
        verify(redissonClient).getBucket("popularity:hot:global", StringCodec.INSTANCE);
    }

    @Test
    void limitIsClampedAndApplied() {
        when(bucket.get()).thenReturn("1:3.0,2:2.0,3:1.0");
        when(auctionRepository.findAllById(anyList())).thenReturn(
            List.of(
                auction(1, "ACTIVE", NOW.plusSeconds(60)),
                auction(2, "ACTIVE", NOW.plusSeconds(60)),
                auction(3, "ACTIVE", NOW.plusSeconds(60))
            )
        );

        assertThat(ids(service.getHotAuctions(null, 2))).containsExactly(1L, 2L);
        assertThat(ids(service.getHotAuctions(null, 0))).containsExactly(1L);
        assertThat(ids(service.getHotAuctions(null, 500))).containsExactly(1L, 2L, 3L);
    }

    @Test
    void emptyCachedListReturnsEmptyWithoutQueryingDb() {
        when(bucket.get()).thenReturn("");
        assertThat(service.getHotAuctions(null, null)).isEmpty();
        verifyNoInteractions(popularityRepository, auctionRepository);
    }

    @Test
    void refreshWritesGlobalAndEachActiveCategory() {
        when(popularityRepository.findHotAuctions(eq(NOW), anyDouble(), anyDouble(), anyDouble(), any(), anyInt())).thenReturn(
            List.of(new HotAuctionScore(1L, 3L, 2.5, 0, 0.5, 0.5))
        );
        when(popularityRepository.findActiveCategoryIds(NOW)).thenReturn(List.of(3L, 4L));

        Map<String, Object> summary = service.refreshHotAuctions();

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(redissonClient, times(3)).getBucket(keys.capture(), eq(StringCodec.INSTANCE));
        assertThat(keys.getAllValues()).containsExactly("popularity:hot:global", "popularity:hot:category:3", "popularity:hot:category:4");
        verify(bucket, times(3)).set("1:2.5", Duration.ofMinutes(10));
        assertThat(summary).containsEntry("globalSize", 1).containsEntry("categoryCount", 2).containsEntry("refreshedAt", NOW);
    }

    @Test
    void redisFailureFallsBackToDirectComputation() {
        when(redissonClient.getBucket(anyString(), eq(StringCodec.INSTANCE))).thenThrow(new IllegalStateException("redis down"));
        when(popularityRepository.findHotAuctions(eq(NOW), anyDouble(), anyDouble(), anyDouble(), isNull(), anyInt())).thenReturn(
            List.of(new HotAuctionScore(1L, 3L, 2.5, 0, 0.5, 0.5))
        );
        when(auctionRepository.findAllById(List.of(1L))).thenReturn(List.of(auction(1, "ACTIVE", NOW.plusSeconds(60))));

        assertThat(ids(service.getHotAuctions(null, null))).containsExactly(1L);
    }
}
