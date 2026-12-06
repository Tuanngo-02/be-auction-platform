package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AiRecommendClientTest {

    @Test
    void validatedDropsBadVectorsAndNormalizes() {
        Map<Long, float[]> raw = new LinkedHashMap<>();
        raw.put(1L, new float[] { 3f, 4f, 0f });
        raw.put(2L, new float[] { 0f, 0f, 2f });
        raw.put(3L, new float[] { Float.NaN, 0f, 1f }); // NaN
        raw.put(4L, new float[] { 1f, 0f }); // sai số chiều
        raw.put(5L, new float[] { 0f, 0f, 0f }); // độ dài 0
        raw.put(6L, new float[] { Float.POSITIVE_INFINITY, 0f, 0f }); // vô cực

        Map<Long, float[]> result = AiRecommendClient.validated(raw);

        assertThat(result).containsOnlyKeys(1L, 2L);
        assertThat(result.get(1L)[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(result.get(1L)[1]).isCloseTo(0.8f, within(1e-6f));
        assertThat(ProductVectorCache.dot(result.get(2L), result.get(2L))).isCloseTo(1.0, within(1e-6));
    }
}
