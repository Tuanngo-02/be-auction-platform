package com.auction.system.service;

import com.auction.system.domain.Complaint;
import com.auction.system.domain.Dispute;
import com.auction.system.domain.Notification;
import java.time.Instant;
import java.util.Collection;
import org.apache.commons.lang3.StringUtils;

/**
 * Suy ra trạng thái khiếu nại vì bảng {@code complaint} không có cột status (giữ nguyên DB).
 * <ul>
 *   <li>RESOLVED: có bản ghi dispute với resolution khác rỗng</li>
 *   <li>WAITING_EVIDENCE: đã tiếp nhận và yêu cầu bổ sung bằng chứng mới nhất mới hơn mọi phản hồi</li>
 *   <li>IN_PROGRESS: đã có người phụ trách (support_admin_id)</li>
 *   <li>PENDING: còn lại</li>
 * </ul>
 */
public final class ComplaintStatusResolver {

    public static final String PENDING = "PENDING";
    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String WAITING_EVIDENCE = "WAITING_EVIDENCE";
    public static final String RESOLVED = "RESOLVED";

    private ComplaintStatusResolver() {}

    /**
     * @param complaintNotifications thông báo đã gắn tiền tố của khiếu nại (có thể null/rỗng)
     */
    public static String resolve(Complaint complaint, Dispute dispute, Collection<Notification> complaintNotifications) {
        if (dispute != null && StringUtils.isNotBlank(dispute.getResolution())) {
            return RESOLVED;
        }
        if (complaint.getSupportAdminId() == null) {
            return PENDING;
        }
        Instant latestEvidenceRequest = null;
        Instant latestResponse = null;
        if (complaintNotifications != null) {
            for (Notification n : complaintNotifications) {
                if (!ComplaintNotificationFormat.matchesComplaint(n.getContent(), complaint.getId()) || n.getCreatedAt() == null) {
                    continue;
                }
                if (ComplaintNotificationFormat.TYPE_EVIDENCE_REQUEST.equalsIgnoreCase(n.getNotificationType())) {
                    latestEvidenceRequest = max(latestEvidenceRequest, n.getCreatedAt());
                } else if (ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE.equalsIgnoreCase(n.getNotificationType())) {
                    latestResponse = max(latestResponse, n.getCreatedAt());
                }
            }
        }
        if (latestEvidenceRequest != null && (latestResponse == null || latestEvidenceRequest.isAfter(latestResponse))) {
            return WAITING_EVIDENCE;
        }
        return IN_PROGRESS;
    }

    private static Instant max(Instant a, Instant b) {
        return a == null || b.isAfter(a) ? b : a;
    }
}
