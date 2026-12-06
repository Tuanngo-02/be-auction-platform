package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MmrRerankerTest {

    private record Item(String id, double rel, float[] vec) {}

    private static float[] unit(float... v) {
        double n = 0;
        for (float x : v) {
            n += (double) x * x;
        }
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = (float) (v[i] / Math.sqrt(n));
        }
        return out;
    }

    /** 8 phiên "Seiko" gần như trùng vector (điểm 0.90 → 0.83) và 4 phiên khác hẳn (0.80, 0.79, 0.5, 0.3). */
    private static List<Item> seikoPool() {
        List<Item> pool = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            pool.add(new Item("S" + i, 0.90 - 0.01 * i, unit(1f, 0.01f * i, 0f, 0f)));
        }
        pool.add(new Item("D1", 0.80, unit(0f, 1f, 0f, 0f)));
        pool.add(new Item("D2", 0.79, unit(0f, 0f, 1f, 0f)));
        pool.add(new Item("D3", 0.50, unit(0f, 0f, 0f, 1f)));
        pool.add(new Item("D4", 0.30, unit(0f, 1f, 1f, 0f)));
        return pool;
    }

    private static List<String> ids(List<Item> items) {
        return items.stream().map(Item::id).toList();
    }

    @Test
    void nearDuplicatesArePushedDownAtLambda07() {
        List<Item> top = MmrReranker.rerank(seikoPool(), Item::rel, Item::vec, 5, 0.7);

        assertThat(top).hasSize(5);
        assertThat(top.get(0).id()).isEqualTo("S0");
        assertThat(ids(top))
            .filteredOn(id -> !id.startsWith("S"))
            .hasSizeGreaterThanOrEqualTo(2);
        assertThat(ids(top)).containsExactly("S0", "D1", "D2", "S1", "S2");
    }

    @Test
    void lambdaOneKeepsOriginalOrder() {
        List<Item> pool = seikoPool();

        assertThat(MmrReranker.rerank(pool, Item::rel, Item::vec, 5, 1.0)).containsExactlyElementsOf(pool.subList(0, 5));
    }

    @Test
    void nonFiniteRelevanceDoesNotBreakRerank() {
        List<Item> pool = List.of(
            new Item("A", Double.NaN, unit(1f, 0f)),
            new Item("B", 0.8, unit(0f, 1f)),
            new Item("C", Double.POSITIVE_INFINITY, unit(1f, 1f))
        );

        List<Item> top = MmrReranker.rerank(pool, Item::rel, Item::vec, 3, 0.7);

        assertThat(ids(top)).hasSize(3).containsExactlyInAnyOrder("A", "B", "C");
        assertThat(ids(top).get(0)).isEqualTo("B");
    }

    @Test
    void poolSmallerThanKReturnsEverything() {
        List<Item> pool = seikoPool().subList(8, 11);

        assertThat(ids(MmrReranker.rerank(pool, Item::rel, Item::vec, 10, 0.7))).containsExactlyInAnyOrder("D1", "D2", "D3");
    }

    @Test
    void itemWithoutVectorHasNoDiversityPenalty() {
        List<Item> pool = List.of(
            new Item("A", 1.0, unit(1f, 0f)),
            new Item("A2", 0.9, unit(1f, 0.01f)),
            new Item("NOVEC", 0.6, null),
            new Item("LOW", 0.0, unit(0f, 1f))
        );

        List<Item> top = MmrReranker.rerank(pool, Item::rel, Item::vec, 4, 0.7);

        // NOVEC: 0.7 × 0.6 = 0.42 > A2: 0.7 × 0.9 − 0.3 × ~1 ≈ 0.33.
        assertThat(ids(top)).containsExactly("A", "NOVEC", "A2", "LOW");
    }

    @Test
    void equalScoresAndSingleItemKeepInputOrder() {
        Map<String, float[]> vec = new LinkedHashMap<>();
        vec.put("X", unit(1f, 0f));
        vec.put("Y", unit(0f, 1f));
        vec.put("Z", unit(1f, 1f));
        List<Item> pool = vec
            .entrySet()
            .stream()
            .map(e -> new Item(e.getKey(), 0.5, e.getValue()))
            .toList();

        assertThat(ids(MmrReranker.rerank(pool, Item::rel, Item::vec, 1, 0.7))).containsExactly("X");
        assertThat(ids(MmrReranker.rerank(pool.subList(0, 1), Item::rel, Item::vec, 3, 0.0))).containsExactly("X");
        assertThat(MmrReranker.rerank(List.<Item>of(), Item::rel, Item::vec, 3, 0.7)).isEmpty();
        assertThat(MmrReranker.rerank(pool, Item::rel, Item::vec, 0, 0.7)).isEmpty();
    }
}
