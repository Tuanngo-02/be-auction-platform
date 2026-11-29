package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.service.dto.SellerProductRequestDTO.AutoAuctionRequest;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Tùy chọn tạo phiên đấu giá tự động" (SEL-02).
 * <p>
 * Không có bảng/cột lưu cấu hình phiên tự động, nên cấu hình được lưu thành một bản ghi {@code auction} của sản phẩm
 * với trạng thái chờ (giá trị dữ liệu trong cột varchar {@code auction.status}):
 * <ul>
 *   <li>{@code AUTO_AFTER_APPROVAL}: mở phiên ngay khi sản phẩm được duyệt (thời lượng = end_at - start_at)</li>
 *   <li>{@code AUTO_SCHEDULED}: mở phiên vào thời điểm đã hẹn</li>
 * </ul>
 * Khi Auction Admin duyệt sản phẩm, phiên chuyển sang {@code PENDING_REVIEW} để được xét duyệt như phiên thường.
 */
@Service
@Transactional
public class AutoAuctionService {

    public static final String STATUS_AFTER_APPROVAL = "AUTO_AFTER_APPROVAL";
    public static final String STATUS_SCHEDULED = "AUTO_SCHEDULED";
    public static final Set<String> AUTO_STATUSES = Set.of(STATUS_AFTER_APPROVAL, STATUS_SCHEDULED);
    private static final Set<Integer> ALLOWED_DURATIONS = Set.of(24, 48, 72);
    private static final String ENTITY_NAME = "autoAuction";

    private final AuctionRepository auctionRepository;

    public AutoAuctionService(AuctionRepository auctionRepository) {
        this.auctionRepository = auctionRepository;
    }

    public static boolean isAuto(String status) {
        return status != null && AUTO_STATUSES.contains(status);
    }

    public Optional<Auction> findAutoAuction(Long productId) {
        return auctionRepository
            .findByProductIdIn(List.of(productId))
            .stream()
            .filter(a -> isAuto(a.getStatus()))
            .findFirst();
    }

    /** Tạo mới / cập nhật / gỡ cấu hình phiên tự động theo yêu cầu (null = giữ nguyên). */
    public void apply(Long productId, AutoAuctionRequest req) {
        if (req == null) {
            return;
        }
        Optional<Auction> existing = findAutoAuction(productId);
        if (!Boolean.TRUE.equals(req.getEnabled())) {
            existing.ifPresent(auctionRepository::delete);
            return;
        }
        if (auctionRepository.existsByProductIdAndStatusNotIn(productId, nonBlockingStatuses())) {
            throw bad("Sản phẩm đã có phiên đấu giá chưa kết thúc", "activeauctionexists");
        }
        validate(req);
        boolean afterApproval = !"SCHEDULED".equalsIgnoreCase(StringUtils.trimToEmpty(req.getStartMode()));
        Instant startAt = afterApproval ? Instant.now().truncatedTo(ChronoUnit.MINUTES) : req.getStartAt();
        Auction auction = existing.orElseGet(Auction::new);
        auction.setProductId(productId);
        auction.setStartingPrice(req.getStartingPrice());
        auction.setReservePrice(req.getReservePrice());
        auction.setBidIncrement(req.getBidIncrement());
        auction.setStartAt(startAt);
        auction.setEndAt(startAt.plus(req.getDurationHours(), ChronoUnit.HOURS));
        auction.setStatus(afterApproval ? STATUS_AFTER_APPROVAL : STATUS_SCHEDULED);
        auctionRepository.save(auction);
    }

    /** Gọi khi sản phẩm được duyệt: chuyển phiên tự động sang chờ xét duyệt phiên. */
    public void activateForApprovedProduct(Long productId) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        findAutoAuction(productId).ifPresent(auction -> {
            Duration duration = Duration.between(auction.getStartAt(), auction.getEndAt());
            boolean shift = STATUS_AFTER_APPROVAL.equals(auction.getStatus()) || !auction.getStartAt().isAfter(now);
            if (shift) {
                auction.setStartAt(now);
                auction.setEndAt(now.plus(duration));
            }
            auction.setStatus("PENDING_REVIEW");
            auctionRepository.save(auction);
        });
    }

    public void deleteForProduct(Long productId) {
        findAutoAuction(productId).ifPresent(auctionRepository::delete);
    }

    /** Thông tin phiên tự động để FE điền lại form chỉnh sửa. */
    public Map<String, Object> describe(Long productId) {
        return findAutoAuction(productId)
            .map(a -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("auctionId", a.getId());
                m.put("auctionType", "ENGLISH");
                m.put("startingPrice", a.getStartingPrice());
                m.put("reservePrice", a.getReservePrice());
                m.put("bidIncrement", a.getBidIncrement());
                m.put("durationHours", Duration.between(a.getStartAt(), a.getEndAt()).toHours());
                m.put("startMode", STATUS_AFTER_APPROVAL.equals(a.getStatus()) ? "AFTER_APPROVAL" : "SCHEDULED");
                m.put("startAt", STATUS_SCHEDULED.equals(a.getStatus()) ? a.getStartAt() : null);
                return m;
            })
            .orElse(null);
    }

    /** Trạng thái phiên không chặn việc tạo phiên mới (đã kết thúc / hủy / từ chối, hoặc chính phiên tự động). */
    public static Set<String> nonBlockingStatuses() {
        return Set.of("FINISHED", "ENDED", "CANCELLED", "REJECTED", STATUS_AFTER_APPROVAL, STATUS_SCHEDULED);
    }

    private void validate(AutoAuctionRequest req) {
        String type = StringUtils.defaultIfBlank(req.getAuctionType(), "ENGLISH").toUpperCase(Locale.ROOT);
        if (!"ENGLISH".equals(type)) {
            throw bad("Hiện chỉ hỗ trợ hình thức đấu giá Anh (tăng dần)", "unsupportedauctiontype");
        }
        if (req.getStartingPrice() == null || req.getStartingPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw bad("Giá khởi điểm phải lớn hơn 0", "invalidstartingprice");
        }
        if (req.getBidIncrement() == null || req.getBidIncrement().compareTo(BigDecimal.ZERO) <= 0) {
            throw bad("Bước giá tối thiểu phải lớn hơn 0", "invalidbidincrement");
        }
        if (req.getReservePrice() != null && req.getReservePrice().compareTo(req.getStartingPrice()) < 0) {
            throw bad("Giá sàn bảo lưu phải lớn hơn hoặc bằng giá khởi điểm", "invalidreserveprice");
        }
        if (req.getDurationHours() == null || !ALLOWED_DURATIONS.contains(req.getDurationHours())) {
            throw bad("Thời lượng phiên chỉ nhận 24, 48 hoặc 72 giờ", "invalidduration");
        }
        if ("SCHEDULED".equalsIgnoreCase(StringUtils.trimToEmpty(req.getStartMode()))) {
            if (req.getStartAt() == null || !req.getStartAt().isAfter(Instant.now())) {
                throw bad("Thời điểm mở phiên phải ở tương lai", "invalidstartat");
            }
        }
    }

    private static BadRequestServiceException bad(String message, String key) {
        return new BadRequestServiceException(message, ENTITY_NAME, key);
    }
}
