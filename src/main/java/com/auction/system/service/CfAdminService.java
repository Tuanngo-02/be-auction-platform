package com.auction.system.service;

import com.auction.system.config.ApplicationProperties;
import com.auction.system.domain.AuditLog;
import com.auction.system.repository.AuditLogRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.CfConfigService.CfConfig;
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

/** Nghiệp vụ API admin của "Người xem phiên này cũng quan tâm": kiểm tra, lưu tham số, ghi audit_log, tính lại. */
@Service
public class CfAdminService {

    private static final String ENTITY_NAME = "cf";
    private static final Logger LOG = LoggerFactory.getLogger(CfAdminService.class);

    /** Body của PUT /api/admin/cf/config; cả 6 trường đều bắt buộc, là số nguyên dương. */
    public record UpdateConfigRequest(
        Integer windowHours,
        Integer minInteractions,
        Integer topSize,
        Integer minItemsToShow,
        Integer lookbackDays,
        Integer maxItemsPerUser
    ) {}

    private final CfConfigService configService;
    private final AlsoInterestedService alsoInterestedService;
    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final ApplicationProperties applicationProperties;

    public CfAdminService(
        CfConfigService configService,
        AlsoInterestedService alsoInterestedService,
        AuditLogRepository auditLogRepository,
        UserRepository userRepository,
        ApplicationProperties applicationProperties
    ) {
        this.configService = configService;
        this.alsoInterestedService = alsoInterestedService;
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
            throw new BadRequestServiceException("Thiếu dữ liệu cấu hình", ENTITY_NAME, "invalidconfig");
        }
        CfConfig next = new CfConfig(
            check(request.windowHours(), CfConfigService.MAX_WINDOW_HOURS, "Cửa sổ thời gian (giờ)", "invalidwindow"),
            check(request.minInteractions(), CfConfigService.MAX_MIN_INTERACTIONS, "Số người tối thiểu", "invalidmininteractions"),
            check(request.topSize(), CfConfigService.MAX_TOP_SIZE, "Số phiên gợi ý", "invalidtopsize"),
            check(request.minItemsToShow(), CfConfigService.MAX_TOP_SIZE, "Số phiên tối thiểu để hiện mục", "invalidminitems"),
            check(request.lookbackDays(), CfConfigService.MAX_LOOKBACK_DAYS, "Số ngày xét hành vi", "invalidlookback"),
            check(request.maxItemsPerUser(), CfConfigService.MAX_ITEMS_PER_USER, "Số phiên tối đa mỗi người", "invalidmaxitems")
        );
        CfConfig before = configService.getConfig();
        CfConfig saved = configService.save(next);
        writeAudit(before, saved);
        // Tham số đổi thì kết quả cũ không còn đúng: xóa cache sau khi commit, lần đọc kế tiếp sẽ tính lại.
        afterCommit(alsoInterestedService::evictAll);
        return toView(saved);
    }

    public Map<String, Object> refresh() {
        return alsoInterestedService.refreshAll();
    }

    private static int check(Integer value, int max, String label, String errorKey) {
        if (value == null || value < 1 || value > max) {
            throw new BadRequestServiceException(label + " phải là số nguyên từ 1 đến " + max, ENTITY_NAME, errorKey);
        }
        return value;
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

    private Map<String, Object> toView(CfConfig cfg) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("windowHours", cfg.windowHours());
        data.put("minInteractions", cfg.minInteractions());
        data.put("topSize", cfg.topSize());
        data.put("minItemsToShow", cfg.minItemsToShow());
        data.put("lookbackDays", cfg.lookbackDays());
        data.put("maxItemsPerUser", cfg.maxItemsPerUser());
        data.put("maxWindowHours", CfConfigService.MAX_WINDOW_HOURS);
        data.put("maxTopSize", CfConfigService.MAX_TOP_SIZE);
        data.put("refreshMs", applicationProperties.getCf().getRefreshMs());
        data.put("formula", "sim(A,B) = C(A,B) / (n(A) + n(B) - C(A,B)); C = users interested in both within windowHours");
        return data;
    }

    private void writeAudit(CfConfig before, CfConfig after) {
        Long actorId = SecurityUtils.getCurrentUserLogin()
            .flatMap(userRepository::findOneByLogin)
            .map(u -> u.getId())
            .orElse(null);
        if (actorId == null) {
            LOG.warn("Không xác định được người đổi tham số CF, bỏ qua audit_log");
            return;
        }
        String action =
            "CF_CONFIG_UPDATE: window %d->%d, minUsers %d->%d, top %d->%d, minItems %d->%d, lookback %d->%d, maxPerUser %d->%d".formatted(
                before.windowHours(),
                after.windowHours(),
                before.minInteractions(),
                after.minInteractions(),
                before.topSize(),
                after.topSize(),
                before.minItemsToShow(),
                after.minItemsToShow(),
                before.lookbackDays(),
                after.lookbackDays(),
                before.maxItemsPerUser(),
                after.maxItemsPerUser()
            );
        AuditLog log = new AuditLog();
        log.setActorId(actorId);
        log.setAction(StringUtils.abbreviate(action, 255));
        log.setActionTime(Instant.now());
        auditLogRepository.save(log);
    }
}
