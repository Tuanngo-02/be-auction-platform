package com.auction.system.service.userevent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Chống ghi trùng VIEW khi người dùng F5 liên tục: mỗi (người dùng hoặc IP khách, phiên, ref) chỉ ghi một VIEW trong
 * {@code application.user-event.view-dedup-seconds} giây (mặc định 60; 0 = tắt).
 * Giữ trong RAM từng instance (không cần chính xác tuyệt đối, chỉ để chặn spam); số khóa bị giới hạn để không phình bộ nhớ.
 */
@Component
public class ViewEventDeduplicator {

    /** Quá ngưỡng này thì dọn khóa hết hạn; dọn xong vẫn quá thì xóa sạch. */
    static final int MAX_KEYS = 50_000;

    private final long windowMillis;
    private final LongSupplier clock;
    private final Map<String, Long> lastSeen = new ConcurrentHashMap<>();

    @Autowired
    public ViewEventDeduplicator(@Value("${application.user-event.view-dedup-seconds:60}") long windowSeconds) {
        this(windowSeconds, System::currentTimeMillis);
    }

    ViewEventDeduplicator(long windowSeconds, LongSupplier clock) {
        this.windowMillis = Math.max(0, windowSeconds) * 1000;
        this.clock = clock;
    }

    /**
     * @param actor login, hoặc "ip:..." với khách; null = không chống trùng được (luôn ghi)
     * @return true nếu nên ghi VIEW này
     */
    public boolean shouldRecord(String actor, Long auctionId, String ref) {
        if (windowMillis == 0 || actor == null || auctionId == null) {
            return true;
        }
        long now = clock.getAsLong();
        String key = actor + '|' + auctionId + '|' + (ref == null ? "" : ref);
        boolean[] record = { false };
        lastSeen.compute(key, (k, last) -> {
            if (last == null || now - last >= windowMillis) {
                record[0] = true;
                return now;
            }
            return last;
        });
        if (record[0] && lastSeen.size() > MAX_KEYS) {
            evict(now);
        }
        return record[0];
    }

    private void evict(long now) {
        lastSeen.values().removeIf(t -> now - t >= windowMillis);
        if (lastSeen.size() > MAX_KEYS) {
            lastSeen.clear();
        }
    }
}
