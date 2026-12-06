package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;

@ExtendWith(MockitoExtension.class)
class TokenRevocationServiceTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RAtomicLong atomicLong;

    private TokenRevocationService service;

    @BeforeEach
    void setUp() {
        service = new TokenRevocationService(redissonClient, 86400, 2592000);
    }

    @Test
    void revokeAllTokens_storesEpochSecondWithTtl() {
        when(redissonClient.getAtomicLong("auth:pwchanged:5")).thenReturn(atomicLong);

        service.revokeAllTokens(5L);

        verify(atomicLong).set(anyLong());
        verify(atomicLong).expire(Duration.ofSeconds(2592000 + 60));
    }

    @Test
    void isRevoked_tokenIssuedBeforeMarker_returnsTrue() {
        long marker = Instant.now().getEpochSecond();
        when(redissonClient.getAtomicLong("auth:pwchanged:5")).thenReturn(atomicLong);
        when(atomicLong.get()).thenReturn(marker);

        assertThat(service.isRevoked(5L, Instant.ofEpochSecond(marker - 10))).isTrue();
        assertThat(service.isRevoked(5L, Instant.ofEpochSecond(marker))).isFalse();
        assertThat(service.isRevoked(5L, Instant.ofEpochSecond(marker + 10))).isFalse();
    }

    @Test
    void isRevoked_noMarker_returnsFalse() {
        when(redissonClient.getAtomicLong("auth:pwchanged:7")).thenReturn(atomicLong);
        when(atomicLong.get()).thenReturn(0L);

        assertThat(service.isRevoked(7L, Instant.now())).isFalse();
    }

    @Test
    void isRevoked_redisError_failsOpen() {
        when(redissonClient.getAtomicLong(anyString())).thenThrow(new IllegalStateException("redis down"));

        assertThat(service.isRevoked(7L, Instant.now())).isFalse();
    }

    @Test
    void isRevoked_missingUserIdOrIssuedAt_returnsFalse() {
        assertThat(service.isRevoked(null, Instant.now())).isFalse();
        assertThat(service.isRevoked(7L, null)).isFalse();
        verifyNoInteractions(redissonClient);
    }
}
