package com.auction.system.service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;

/**
 * Xếp lại theo MMR (Maximal Marginal Relevance) để danh sách gợi ý đa dạng hơn.
 *
 * <pre>
 * chọn tham lam: argmax  λ × rel_chuẩn_hóa(i) − (1 − λ) × max_{j đã chọn} cosine(i, j)
 * </pre>
 *
 * <ul>
 *   <li>rel chuẩn hóa min–max trong pool; pool 1 phần tử hoặc mọi điểm bằng nhau thì rel = 1.</li>
 *   <li>cosine = tích vô hướng ({@link ProductVectorCache#dot}); phần tử thiếu vector (hoặc khác số chiều) có độ giống 0;
 *       cosine âm tính là 0 (không thưởng cho phần tử "ngược hướng").</li>
 *   <li>Hòa điểm thì giữ thứ tự đầu vào; λ ≥ 1 trả đúng thứ tự cũ.</li>
 * </ul>
 */
public final class MmrReranker {

    private static final double EPS = 1e-12;

    private MmrReranker() {}

    /**
     * @param pool      ứng viên đã sắp theo độ liên quan giảm dần
     * @param relevance điểm liên quan của mỗi ứng viên
     * @param vector    vector đã chuẩn hóa L2 (có thể null)
     * @param k         số phần tử cần lấy
     * @param lambda    trong [0, 1]; 1 = chỉ theo độ liên quan
     */
    public static <T> List<T> rerank(List<T> pool, ToDoubleFunction<T> relevance, Function<T, float[]> vector, int k, double lambda) {
        int n = Math.min(Math.max(k, 0), pool.size());
        if (n == 0) {
            return List.of();
        }
        if (lambda >= 1) {
            return List.copyOf(pool.subList(0, n));
        }
        int size = pool.size();
        double[] rel = new double[size];
        float[][] vecs = new float[size][];
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < size; i++) {
            rel[i] = relevance.applyAsDouble(pool.get(i));
            // Điểm không hữu hạn (NaN / Infinity) coi như 0 để không làm hỏng chuẩn hóa min-max.
            if (!Double.isFinite(rel[i])) {
                rel[i] = 0;
            }
            vecs[i] = vector.apply(pool.get(i));
            min = Math.min(min, rel[i]);
            max = Math.max(max, rel[i]);
        }
        double range = max - min;
        for (int i = 0; i < size; i++) {
            rel[i] = range <= EPS ? 1 : (rel[i] - min) / range;
        }

        double[] maxSim = new double[size];
        boolean[] picked = new boolean[size];
        List<T> result = new ArrayList<>(n);
        while (result.size() < n) {
            int best = -1;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < size; i++) {
                if (picked[i]) {
                    continue;
                }
                double s = lambda * rel[i] - (1 - lambda) * maxSim[i];
                if (s > bestScore + EPS) {
                    bestScore = s;
                    best = i;
                }
            }
            if (best == -1) {
                // Phòng hờ: mọi điểm đều không so sánh được → lấy phần tử đầu tiên chưa chọn.
                for (int i = 0; i < size; i++) {
                    if (!picked[i]) {
                        best = i;
                        break;
                    }
                }
            }
            picked[best] = true;
            result.add(pool.get(best));
            float[] chosen = vecs[best];
            if (chosen == null) {
                continue;
            }
            for (int i = 0; i < size; i++) {
                if (!picked[i] && vecs[i] != null && vecs[i].length == chosen.length) {
                    double sim = ProductVectorCache.dot(vecs[i], chosen);
                    if (Double.isFinite(sim)) {
                        maxSim[i] = Math.max(maxSim[i], sim);
                    }
                }
            }
        }
        return result;
    }
}
