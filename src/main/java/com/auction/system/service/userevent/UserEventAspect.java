package com.auction.system.service.userevent;

import com.auction.system.security.SecurityUtils;
import com.auction.system.service.ExploreMetricsService;
import com.auction.system.service.UserEventService;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.security.Principal;
import java.time.Instant;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Bắt hành vi người dùng để ghi {@code user_event} mà không phải sửa các service có sẵn.
 *
 * <ul>
 *   <li>VIEW: PublicAuctionService.getAuction (thành công); kèm {@code ref} (foryou_personal / foryou_explore) lấy từ tham số
 *       {@code ?ref=} của request, hoặc từ URL trang trong header Referer (trang chi tiết mở bằng /auctions/{id}?ref=...)</li>
 *   <li>WATCH / UNWATCH: WatchlistService.addWatchlist / removeWatchlist (thành công)</li>
 *   <li>JOIN: BiddingService.confirmDeposit (đặt cọc thành công = tham gia phiên)</li>
 *   <li>BID: BiddingService.placeBidRealtime (chỉ ghi khi thật sự có bid hợp lệ mới)</li>
 * </ul>
 *
 * Aspect đứng ngoài advice transaction (order HIGHEST_PRECEDENCE + 10, vẫn sau ExposeInvocationInterceptor) để chạy sau khi service đã commit.
 * Mọi lỗi khi ghi đều bị nuốt (ở đây và trong {@link UserEventService}, chạy trên executor riêng có giới hạn, đầy thì bỏ sự kiện);
 * request gốc đã commit không bao giờ bị biến thành lỗi 500 vì việc ghi nhật ký.
 * VIEW được chống trùng theo (người dùng / IP khách, phiên, ref) trong một khoảng ngắn ({@link ViewEventDeduplicator}).
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class UserEventAspect {

    private static final Logger LOG = LoggerFactory.getLogger(UserEventAspect.class);

    private final UserEventService userEventService;
    private final ViewEventDeduplicator viewDeduplicator;

    public UserEventAspect(UserEventService userEventService, ViewEventDeduplicator viewDeduplicator) {
        this.userEventService = userEventService;
        this.viewDeduplicator = viewDeduplicator;
    }

    @AfterReturning("execution(* com.auction.system.service.PublicAuctionService.getAuction(Long)) && args(auctionId)")
    public void afterView(Long auctionId) {
        try {
            String login = currentLogin();
            String ref = currentRef();
            String actor = login != null ? login : anonymousKey();
            if (viewDeduplicator.shouldRecord(actor, auctionId, ref)) {
                userEventService.record(login, auctionId, UserEventService.VIEW, Instant.now(), ref);
            }
        } catch (RuntimeException e) {
            logSkipped(UserEventService.VIEW, auctionId, e);
        }
    }

    @AfterReturning("execution(* com.auction.system.service.WatchlistService.addWatchlist(Long)) && args(auctionId)")
    public void afterWatch(Long auctionId) {
        safeRecord(auctionId, UserEventService.WATCH);
    }

    @AfterReturning("execution(* com.auction.system.service.WatchlistService.removeWatchlist(Long)) && args(auctionId)")
    public void afterUnwatch(Long auctionId) {
        safeRecord(auctionId, UserEventService.UNWATCH);
    }

    @AfterReturning("execution(* com.auction.system.service.BiddingService.confirmDeposit(Long, ..)) && args(auctionId, ..)")
    public void afterJoin(Long auctionId) {
        safeRecord(auctionId, UserEventService.JOIN);
    }

    @Around(
        "execution(* com.auction.system.service.BiddingService.placeBidRealtime(Long, java.security.Principal, ..)) && args(auctionId, principal, ..)"
    )
    public Object aroundBid(ProceedingJoinPoint pjp, Long auctionId, Principal principal) throws Throwable {
        Instant since = Instant.now();
        Object result = pjp.proceed();
        if (principal != null) {
            try {
                userEventService.recordBidIfPlaced(principal.getName(), auctionId, since);
            } catch (RuntimeException e) {
                logSkipped(UserEventService.BID, auctionId, e);
            }
        }
        return result;
    }

    private void safeRecord(Long auctionId, String eventType) {
        try {
            userEventService.record(currentLogin(), auctionId, eventType, Instant.now());
        } catch (RuntimeException e) {
            logSkipped(eventType, auctionId, e);
        }
    }

    /** Ví dụ executor đầy (TaskRejectedException) hoặc lỗi bất ngờ: bỏ sự kiện, không ảnh hưởng request. */
    private static void logSkipped(String eventType, Long auctionId, RuntimeException e) {
        LOG.warn("Bỏ qua ghi user_event {} auction={}: {}", eventType, auctionId, e.toString());
    }

    /** Khóa chống trùng VIEW cho khách: IP (ưu tiên X-Forwarded-For đầu tiên); null nếu không có request. */
    static String anonymousKey() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) {
            return null;
        }
        HttpServletRequest request = attrs.getRequest();
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
        return ip == null ? null : "ip:" + ip;
    }

    /** Ref của request hiện tại: tham số ?ref= trước, sau đó tham số ref trong URL Referer; chỉ nhận giá trị hợp lệ. */
    static String currentRef() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) {
            return null;
        }
        HttpServletRequest request = attrs.getRequest();
        String ref = ExploreMetricsService.normalizeRef(request.getParameter("ref"));
        if (ref != null) {
            return ref;
        }
        return ExploreMetricsService.normalizeRef(refFromUrl(request.getHeader("Referer")));
    }

    static String refFromUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            String query = URI.create(url.trim()).getRawQuery();
            if (query == null) {
                return null;
            }
            for (String part : query.split("&")) {
                if (part.startsWith("ref=")) {
                    return part.substring(4);
                }
            }
        } catch (IllegalArgumentException ignored) {
            // Referer lỗi định dạng: bỏ qua
        }
        return null;
    }

    private static String currentLogin() {
        return SecurityUtils.getCurrentUserLogin()
            .filter(l -> !"anonymousUser".equals(l))
            .orElse(null);
    }
}
