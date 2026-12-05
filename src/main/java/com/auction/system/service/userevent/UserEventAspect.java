package com.auction.system.service.userevent;

import com.auction.system.security.SecurityUtils;
import com.auction.system.service.UserEventService;
import java.security.Principal;
import java.time.Instant;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Bắt hành vi người dùng để ghi {@code user_event} mà không phải sửa các service có sẵn.
 *
 * <ul>
 *   <li>VIEW: PublicAuctionService.getAuction (thành công)</li>
 *   <li>WATCH / UNWATCH: WatchlistService.addWatchlist / removeWatchlist (thành công)</li>
 *   <li>JOIN: BiddingService.confirmDeposit (đặt cọc thành công = tham gia phiên)</li>
 *   <li>BID: BiddingService.placeBidRealtime (chỉ ghi khi thật sự có bid hợp lệ mới)</li>
 * </ul>
 *
 * Aspect đứng ngoài advice transaction (order HIGHEST_PRECEDENCE + 10, vẫn sau ExposeInvocationInterceptor) để chạy sau khi service đã commit.
 * Mọi lỗi khi ghi đều bị nuốt trong {@link UserEventService}; request gốc không bị ảnh hưởng.
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class UserEventAspect {

    private final UserEventService userEventService;

    public UserEventAspect(UserEventService userEventService) {
        this.userEventService = userEventService;
    }

    @AfterReturning("execution(* com.auction.system.service.PublicAuctionService.getAuction(Long)) && args(auctionId)")
    public void afterView(Long auctionId) {
        userEventService.record(currentLogin(), auctionId, UserEventService.VIEW, Instant.now());
    }

    @AfterReturning("execution(* com.auction.system.service.WatchlistService.addWatchlist(Long)) && args(auctionId)")
    public void afterWatch(Long auctionId) {
        userEventService.record(currentLogin(), auctionId, UserEventService.WATCH, Instant.now());
    }

    @AfterReturning("execution(* com.auction.system.service.WatchlistService.removeWatchlist(Long)) && args(auctionId)")
    public void afterUnwatch(Long auctionId) {
        userEventService.record(currentLogin(), auctionId, UserEventService.UNWATCH, Instant.now());
    }

    @AfterReturning("execution(* com.auction.system.service.BiddingService.confirmDeposit(Long, ..)) && args(auctionId, ..)")
    public void afterJoin(Long auctionId) {
        userEventService.record(currentLogin(), auctionId, UserEventService.JOIN, Instant.now());
    }

    @Around(
        "execution(* com.auction.system.service.BiddingService.placeBidRealtime(Long, java.security.Principal, ..)) && args(auctionId, principal, ..)"
    )
    public Object aroundBid(ProceedingJoinPoint pjp, Long auctionId, Principal principal) throws Throwable {
        Instant since = Instant.now();
        Object result = pjp.proceed();
        if (principal != null) {
            userEventService.recordBidIfPlaced(principal.getName(), auctionId, since);
        }
        return result;
    }

    private static String currentLogin() {
        return SecurityUtils.getCurrentUserLogin()
            .filter(l -> !"anonymousUser".equals(l))
            .orElse(null);
    }
}
