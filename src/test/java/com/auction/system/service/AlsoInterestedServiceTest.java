package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.auction.system.domain.Auction;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.CoOccurrenceRepository;
import com.auction.system.repository.CoOccurrenceRepository.CoOccurrence;
import com.auction.system.service.CfConfigService.CfConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;

@ExtendWith(MockitoExtension.class)
class AlsoInterestedServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
    private static final long A = 1L;

    @Mock
    private CoOccurrenceRepository coOccurrenceRepository;

    @Mock
    private CfConfigService configService;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private PublicAuctionService publicAuctionService;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RBucket<Object> bucket;

    @Mock
    private RLock lock;

    private AlsoInterestedService service;

    @BeforeEach
    void setUp() {
        service = new AlsoInterestedService(coOccurrenceRepository, configService, auctionRepository, publicAuctionService, redissonClient);
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        lenient().when(configService.getConfig()).thenReturn(CfConfig.defaults());
        lenient()
            .when(redissonClient.getBucket(anyString(), eq(StringCodec.INSTANCE)))
            .thenReturn(bucket);
        lenient().when(auctionRepository.existsById(A)).thenReturn(true);
        lenient().when(redissonClient.getLock(anyString())).thenReturn(lock);
        try {
            lenient()
                .when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class)))
                .thenReturn(true);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        lenient().when(lock.isHeldByCurrentThread()).thenReturn(true);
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

    private static CoOccurrence pair(long other, long co, long n, double sim) {
        return new CoOccurrence(A, other, co, n, sim);
    }

    private void activeAuctions(long... ids) {
        List<Auction> list = new ArrayList<>();
        for (long id : ids) {
            list.add(auction(id, "ACTIVE", NOW.plus(Duration.ofHours(5))));
        }
        lenient().when(auctionRepository.findAllById(anyList())).thenReturn(list);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> ids(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("items"))
            .stream()
            .map(c -> c.get("auctionId"))
            .toList();
    }

    @Test
    void emptyCacheComputesOnlyThisAuctionAndWritesCache() {
        when(bucket.get()).thenReturn(null);
        when(coOccurrenceRepository.findCoOccurrences(eq(A), any(), anyLong(), anyInt(), anyInt())).thenReturn(
            List.of(pair(2, 4, 6, 0.667), pair(3, 2, 6, 0.333), pair(4, 2, 6, 0.3))
        );
        activeAuctions(2, 3, 4);

        Map<String, Object> result = service.getAlsoInterested(A, null);

        assertThat(result.get("available")).isEqualTo(true);
        assertThat(result.get("interestedUsers")).isEqualTo(6L);
        assertThat(ids(result)).containsExactly(2L, 3L, 4L);
        verify(coOccurrenceRepository).findCoOccurrences(
            eq(A),
            eq(NOW.minus(Duration.ofDays(30))),
            eq(Duration.ofHours(24).toSeconds()),
            eq(5),
            eq(50)
        );
        ArgumentCaptor<Object> json = ArgumentCaptor.forClass(Object.class);
        verify(bucket).set(json.capture(), eq(AlsoInterestedService.CACHE_TTL));
        assertThat((String) json.getValue())
            .contains("\"n\":6")
            .contains("\"auctionId\":2")
            .contains("\"score\":0.667");
    }

    @Test
    void cachedResultIsUsedWithoutQuery() {
        when(bucket.get()).thenReturn(
            "{\"n\":12,\"items\":[{\"auctionId\":3,\"score\":0.5},{\"auctionId\":2,\"score\":0.4},{\"auctionId\":4,\"score\":0.2}]}"
        );
        activeAuctions(2, 3, 4);

        Map<String, Object> result = service.getAlsoInterested(A, 2);

        assertThat(result.get("available")).isEqualTo(true);
        assertThat(result.get("interestedUsers")).isEqualTo(12L);
        // Giữ thứ tự cache, cắt theo limit.
        assertThat(ids(result)).containsExactly(3L, 2L);
        verifyNoInteractions(coOccurrenceRepository);
    }

    @Test
    void auctionThatJustEndedIsDropped() {
        when(bucket.get()).thenReturn(
            "{\"n\":8,\"items\":[{\"auctionId\":2,\"score\":0.9},{\"auctionId\":3,\"score\":0.8},{\"auctionId\":4,\"score\":0.7},{\"auctionId\":5,\"score\":0.6},{\"auctionId\":6,\"score\":0.5}]}"
        );
        when(auctionRepository.findAllById(anyList())).thenReturn(
            List.of(
                auction(2, "ACTIVE", NOW.minusSeconds(1)), // vừa hết giờ
                auction(3, "FINISHED", NOW.plusSeconds(3600)),
                auction(4, "ACTIVE", NOW.plusSeconds(3600)),
                auction(5, "ACTIVE", NOW.plusSeconds(3600)),
                auction(6, "ACTIVE", NOW.plusSeconds(3600))
            )
        );

        Map<String, Object> result = service.getAlsoInterested(A, null);

        assertThat(result.get("available")).isEqualTo(true);
        assertThat(ids(result)).containsExactly(4L, 5L, 6L);
    }

    @Test
    void notAvailableWhenFewerThanMinInteractions() {
        when(bucket.get()).thenReturn(null);
        when(coOccurrenceRepository.findCoOccurrences(eq(A), any(), anyLong(), anyInt(), anyInt())).thenReturn(List.of());
        when(coOccurrenceRepository.countInterestedUsers(eq(A), any())).thenReturn(3L);

        Map<String, Object> result = service.getAlsoInterested(A, null);

        assertThat(result.get("available")).isEqualTo(false);
        assertThat(result.get("interestedUsers")).isEqualTo(3L);
        assertThat((List<?>) result.get("items")).isEmpty();
    }

    @Test
    void notAvailableWhenFewerThanMinItemsToShow() {
        when(bucket.get()).thenReturn("{\"n\":9,\"items\":[{\"auctionId\":2,\"score\":0.9},{\"auctionId\":3,\"score\":0.8}]}");
        activeAuctions(2, 3);

        Map<String, Object> result = service.getAlsoInterested(A, null);

        assertThat(result.get("available")).isEqualTo(false);
        assertThat(result.get("interestedUsers")).isEqualTo(9L);
        assertThat((List<?>) result.get("items")).isEmpty();
    }

    @Test
    void notAvailableWhenEndedAuctionsLeaveTooFewItems() {
        when(bucket.get()).thenReturn(
            "{\"n\":9,\"items\":[{\"auctionId\":2,\"score\":0.9},{\"auctionId\":3,\"score\":0.8},{\"auctionId\":4,\"score\":0.7}]}"
        );
        when(auctionRepository.findAllById(anyList())).thenReturn(
            List.of(
                auction(2, "ACTIVE", NOW.plusSeconds(3600)),
                auction(3, "ACTIVE", NOW.plusSeconds(3600)),
                auction(4, "ACTIVE", NOW.minusSeconds(10))
            )
        );

        assertThat(service.getAlsoInterested(A, null).get("available")).isEqualTo(false);
    }

    @Test
    void emptyResultIsCachedWithShortTtl() {
        when(bucket.get()).thenReturn(null);
        when(coOccurrenceRepository.findCoOccurrences(eq(A), any(), anyLong(), anyInt(), anyInt())).thenReturn(List.of());
        when(coOccurrenceRepository.countInterestedUsers(eq(A), any())).thenReturn(1L);

        service.getAlsoInterested(A, null);

        verify(bucket).set(anyString(), eq(AlsoInterestedService.EMPTY_CACHE_TTL));
        verify(lock).unlock();
    }

    @Test
    void lockNotAcquiredDoesNotQueryAndReturnsUnavailable() throws InterruptedException {
        when(bucket.get()).thenReturn(null);
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(false);

        Map<String, Object> result = service.getAlsoInterested(A, null);

        assertThat(result.get("available")).isEqualTo(false);
        verifyNoInteractions(coOccurrenceRepository);
        verify(bucket, never()).set(any(), any(Duration.class));
    }

    @Test
    void unknownAuctionIsNotFound() {
        when(auctionRepository.existsById(99L)).thenReturn(false);
        assertThatThrownBy(() -> service.getAlsoInterested(99L, null)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void refreshAllGroupsTopItemsPerAuctionAndWritesEachKey() {
        when(configService.getConfig()).thenReturn(new CfConfig(24, 5, 2, 3, 30, 50));
        when(coOccurrenceRepository.findCoOccurrences(isNull(), any(), anyLong(), anyInt(), anyInt())).thenReturn(
            List.of(pair(2, 2, 6, 0.3), pair(3, 4, 6, 0.667), pair(4, 3, 6, 0.3), new CoOccurrence(7L, 2L, 5, 9, 0.5))
        );

        Map<String, Object> summary = service.refreshAll();

        assertThat(summary.get("auctionCount")).isEqualTo(2);
        verify(redissonClient).getBucket(AlsoInterestedService.cacheKey(A), StringCodec.INSTANCE);
        verify(redissonClient).getBucket(AlsoInterestedService.cacheKey(7L), StringCodec.INSTANCE);
        ArgumentCaptor<Object> json = ArgumentCaptor.forClass(Object.class);
        verify(bucket, times(2)).set(json.capture(), eq(AlsoInterestedService.CACHE_TTL));
        // A: top 2 theo sim; hòa 0.3 thì phiên có nhiều người chung hơn (4: 3 người) đứng trước.
        assertThat((String) json.getAllValues().get(0)).isEqualTo(
            "{\"n\":6,\"items\":[{\"auctionId\":3,\"score\":0.667},{\"auctionId\":4,\"score\":0.3}]}"
        );
    }

    @Test
    void refreshAllSurvivesQueryError() {
        when(coOccurrenceRepository.findCoOccurrences(isNull(), any(), anyLong(), anyInt(), anyInt())).thenThrow(
            new IllegalStateException("db down")
        );

        assertThat(service.refreshAll()).containsEntry("error", "db down");
    }
}
