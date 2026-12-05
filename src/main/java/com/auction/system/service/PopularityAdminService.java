package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.AuditLog;
import com.auction.system.repository.AuditLogRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.PopularityConfigService.PopularityConfig;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Nghiệp vụ API admin của "Phiên hot": kiểm tra dữ liệu, lưu cấu hình, ghi audit_log, tính lại danh sách. */
@Service
public class PopularityAdminService {

    private static final String ENTITY_NAME = "popularity";
    private static final BigDecimal MAX_WEIGHT = new BigDecimal("1000");
    private static final Logger LOG = LoggerFactory.getLogger(PopularityAdminService.class);

    /** Body của PUT /api/admin/popularity/config; cả 4 trường đều bắt buộc. */
    public record UpdateConfigRequest(BigDecimal weightBidder, BigDecimal weightPrice, BigDecimal weightTime, Integer topSize) {}

    private final PopularityConfigService configService;
    private final PopularityService popularityService;
    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final ApplicationProperties applicationProperties;

    public PopularityAdminService(
        PopularityConfigService configService,
        PopularityService popularityService,
        AuditLogRepository auditLogRepository,
        UserRepository userRepository,
        ApplicationProperties applicationProperties
    ) {
        this.configService = configService;
        this.popularityService = popularityService;
        this.auditLogRepository = auditLogRepository;
        this.userRepository = userRepository;
        this.applicationProperties = applicationProperties;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getConfig() {
        return toView(configService.getConfig());
    }

    @Transactional
    public Map<String, Object> updateConfig(UpdateConfigRequest request) {
        if (request == null) {
            throw new BadRequestServiceException("Thiếu dữ liệu cấu hình", ENTITY_NAME, "invalidweight");
        }
        double bidder = weight(request.weightBidder());
        double price = weight(request.weightPrice());
        double time = weight(request.weightTime());
        Integer topSize = request.topSize();
        if (topSize == null || topSize < 1 || topSize > PopularityConfigService.MAX_TOP_SIZE) {
            throw new BadRequestServiceException(
                "Số phiên hiển thị phải từ 1 đến " + PopularityConfigService.MAX_TOP_SIZE,
                ENTITY_NAME,
                "invalidtopsize"
            );
        }

        PopularityConfig before = configService.getConfig();
        PopularityConfig saved = configService.save(new PopularityConfig(bidder, price, time, topSize));
        writeAudit(before, saved);
        // Trọng số đổi thì danh sách cũ không còn đúng: xóa cache sau khi commit, lần đọc kế tiếp sẽ tính lại.
        afterCommit(popularityService::evictAll);
        return toView(saved);
    }

    public Map<String, Object> refresh() {
        return popularityService.refreshHotAuctions();
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        action.run();
                    }
                }
            );
        } else {
            action.run();
        }
    }

    private static double weight(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.compareTo(MAX_WEIGHT) > 0) {
            throw new BadRequestServiceException("Trọng số phải là số từ 0 đến " + MAX_WEIGHT, ENTITY_NAME, "invalidweight");
        }
        return value.doubleValue();
    }

    private Map<String, Object> toView(PopularityConfig cfg) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("weightBidder", cfg.weightBidder());
        data.put("weightPrice", cfg.weightPrice());
        data.put("weightTime", cfg.weightTime());
        data.put("topSize", cfg.topSize());
        data.put("maxTopSize", PopularityConfigService.MAX_TOP_SIZE);
        data.put("refreshMs", applicationProperties.getPopularity().getRefreshMs());
        data.put(
            "formula",
            "hot_score = rank%(bids + weightBidder*bidders) + weightPrice*rank%(cheap vs category median) + weightTime*rank%(ending soon)"
        );
        return data;
    }

    private void writeAudit(PopularityConfig before, PopularityConfig after) {
        Long actorId = SecurityUtils.getCurrentUserLogin()
            .flatMap(userRepository::findOneByLogin)
            .map(u -> u.getId())
            .orElse(null);
        if (actorId == null) {
            LOG.warn("Không xác định được người đổi trọng số Phiên hot, bỏ qua audit_log");
            return;
        }
        String action = String.format(
            "POPULARITY_CONFIG_UPDATE: bidder %s->%s, price %s->%s, time %s->%s, top %d->%d",
            num(before.weightBidder()),
            num(after.weightBidder()),
            num(before.weightPrice()),
            num(after.weightPrice()),
            num(before.weightTime()),
            num(after.weightTime()),
            before.topSize(),
            after.topSize()
        );
        AuditLog log = new AuditLog();
        log.setActorId(actorId);
        log.setAction(StringUtils.abbreviate(action, 255));
        log.setActionTime(Instant.now());
        auditLogRepository.save(log);
    }

    private static String num(double v) {
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }
}
