package com.auction.system.config;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Executor riêng cho hệ gợi ý, tách khỏi {@code taskExecutor} dùng chung (mail...):
 *
 * <ul>
 *   <li>{@code userEventExecutor}: ghi {@code user_event} (VIEW/WATCH/JOIN/BID). Hàng đợi có giới hạn; đầy thì BỎ sự kiện
 *       (chỉ ghi log), không bao giờ ném {@code TaskRejectedException} về luồng request.</li>
 *   <li>{@code recommendationExecutor}: sinh vector sở thích ngay sau khi người dùng lưu sở thích (gọi HTTP sang
 *       ai-recommend-service). Đầy thì bỏ; job đồng bộ định kỳ sẽ làm lại.</li>
 * </ul>
 *
 * Cùng profile với {@link AsyncConfiguration} (nơi bật {@code @EnableAsync}); trong test {@code @Async} chạy đồng bộ.
 */
@Configuration
@Profile("!testdev & !testprod")
public class RecommendationAsyncConfiguration {

    public static final String USER_EVENT_EXECUTOR = "userEventExecutor";
    public static final String RECOMMENDATION_EXECUTOR = "recommendationExecutor";

    private static final Logger LOG = LoggerFactory.getLogger(RecommendationAsyncConfiguration.class);

    @Bean(name = USER_EVENT_EXECUTOR)
    public Executor userEventExecutor(
        @Value("${application.user-event.executor.core-size:2}") int coreSize,
        @Value("${application.user-event.executor.max-size:4}") int maxSize,
        @Value("${application.user-event.executor.queue-capacity:2000}") int queueCapacity
    ) {
        return build("user-event-", coreSize, maxSize, queueCapacity);
    }

    @Bean(name = RECOMMENDATION_EXECUTOR)
    public Executor recommendationExecutor(
        @Value("${application.ai-recommend.executor.core-size:1}") int coreSize,
        @Value("${application.ai-recommend.executor.max-size:2}") int maxSize,
        @Value("${application.ai-recommend.executor.queue-capacity:200}") int queueCapacity
    ) {
        return build("recommend-", coreSize, maxSize, queueCapacity);
    }

    private static ThreadPoolTaskExecutor build(String prefix, int coreSize, int maxSize, int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(Math.max(1, coreSize));
        executor.setMaxPoolSize(Math.max(Math.max(1, coreSize), maxSize));
        executor.setQueueCapacity(Math.max(1, queueCapacity));
        executor.setThreadNamePrefix(prefix);
        executor.setRejectedExecutionHandler(new DiscardAndLogPolicy(prefix));
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }

    /** Bỏ tác vụ khi hàng đợi đầy; log cảnh báo ở lần đầu và mỗi 1000 lần sau đó để không làm ngập log. */
    static final class DiscardAndLogPolicy implements java.util.concurrent.RejectedExecutionHandler {

        private final String name;
        private final AtomicLong dropped = new AtomicLong();

        DiscardAndLogPolicy(String name) {
            this.name = name;
        }

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor executor) {
            long n = dropped.incrementAndGet();
            if (n == 1 || n % 1000 == 0) {
                LOG.warn("Executor {} đầy (queue={}), đã bỏ {} tác vụ", name, executor.getQueue().size(), n);
            }
        }
    }
}
