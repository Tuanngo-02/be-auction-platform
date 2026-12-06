package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.PageResponseDTO;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nghiệp vụ Support Admin (API 111–114, 119, 120). Trạng thái khiếu nại được suy ra bằng
 * {@link ComplaintStatusResolver}; phản hồi/yêu cầu bổ sung là Notification có tiền tố {@code [KN-<id>] }.
 */
@Service
@Transactional(readOnly = true)
public class SupportAdminService {

    private static final String ENTITY_NAME = "supportAdmin";
    private static final int MIN_CONTENT = 10;
    private static final int MAX_CONTENT = 1000;

    private final ComplaintRepository complaintRepository;
    private final DisputeRepository disputeRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final AuditLogRepository auditLogRepository;

    public SupportAdminService(
        ComplaintRepository complaintRepository,
        DisputeRepository disputeRepository,
        NotificationRepository notificationRepository,
        NotificationService notificationService,
        UserRepository userRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        AuctionOrderRepository auctionOrderRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        AuditLogRepository auditLogRepository
    ) {
        this.complaintRepository = complaintRepository;
        this.disputeRepository = disputeRepository;
        this.notificationRepository = notificationRepository;
        this.notificationService = notificationService;
        this.userRepository = userRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.auditLogRepository = auditLogRepository;
    }

    // ------------------------------------------------------------------ queries

    public Map<String, Object> getOverview() {
        User me = currentUser();
        List<ComplaintView> views = loadViews(complaintRepository.findAll());
        Instant weekAgo = Instant.now().minus(7, ChronoUnit.DAYS);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(
            "pending",
            views
                .stream()
                .filter(v -> ComplaintStatusResolver.PENDING.equals(v.status()))
                .count()
        );
        data.put(
            "inProgress",
            views
                .stream()
                .filter(v -> ComplaintStatusResolver.IN_PROGRESS.equals(v.status()))
                .count()
        );
        data.put(
            "waitingEvidence",
            views
                .stream()
                .filter(v -> ComplaintStatusResolver.WAITING_EVIDENCE.equals(v.status()))
                .count()
        );
        data.put(
            "resolved",
            views
                .stream()
                .filter(v -> ComplaintStatusResolver.RESOLVED.equals(v.status()))
                .count()
        );
        data.put(
            "assignedToMe",
            views
                .stream()
                .filter(v -> me.getId().equals(v.complaint().getSupportAdminId()) && !ComplaintStatusResolver.RESOLVED.equals(v.status()))
                .count()
        );
        data.put(
            "newLast7Days",
            views
                .stream()
                .filter(v -> v.complaint().getCreatedAt() != null && v.complaint().getCreatedAt().isAfter(weekAgo))
                .count()
        );
        return data;
    }

    public PageResponseDTO<Map<String, Object>> listComplaints(String status, Boolean assignedToMe, String keyword, int page, int size) {
        User me = currentUser();
        String statusFilter = StringUtils.isBlank(status) ? null : status.trim().toUpperCase(Locale.ROOT);
        String kw = StringUtils.trimToNull(keyword);
        // Lọc "được giao cho tôi" ngay ở DB; trạng thái là giá trị suy ra (dispute + notification) nên vẫn lọc trong bộ nhớ
        List<Complaint> complaints = Boolean.TRUE.equals(assignedToMe)
            ? complaintRepository.findBySupportAdminId(me.getId())
            : complaintRepository.findAll();
        List<ComplaintView> views = loadViews(complaints)
            .stream()
            .filter(v -> statusFilter == null || "ALL".equals(statusFilter) || statusFilter.equals(v.status()))
            .toList();
        if (kw != null) {
            // Nạp tên người gửi theo lô (1 truy vấn) thay vì tra từng người cho mỗi khiếu nại
            Map<Long, String> requesterNames = userNames(
                views
                    .stream()
                    .map(v -> v.complaint().getRequesterId())
                    .toList()
            );
            views = views
                .stream()
                .filter(
                    v ->
                        StringUtils.containsIgnoreCase(v.complaint().getComplaintContent(), kw) ||
                        StringUtils.containsIgnoreCase(requesterNames.get(v.complaint().getRequesterId()), kw) ||
                        kw.equals(String.valueOf(v.complaint().getId()))
                )
                .toList();
        }
        List<ComplaintView> sorted = views
            .stream()
            .sorted(
                Comparator.comparing((ComplaintView v) -> v.complaint().getCreatedAt(), Comparator.nullsLast(Comparator.reverseOrder()))
            )
            .toList();

        // Phân trang trước, rồi mới nạp tên người dùng theo lô cho các dòng của trang hiện tại
        PageResponseDTO<ComplaintView> viewPage = paginate(sorted, page, size);
        List<Long> pageUserIds = new ArrayList<>();
        for (ComplaintView v : viewPage.getItems()) {
            pageUserIds.add(v.complaint().getRequesterId());
            pageUserIds.add(v.complaint().getSupportAdminId());
        }
        Map<Long, String> names = userNames(pageUserIds);
        List<Map<String, Object>> rows = viewPage
            .getItems()
            .stream()
            .map(v -> {
                Complaint c = v.complaint();
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("complaintId", c.getId());
                row.put("requesterId", c.getRequesterId());
                row.put("requesterName", c.getRequesterId() == null ? null : names.get(c.getRequesterId()));
                row.put("supportAdminId", c.getSupportAdminId());
                row.put("supportAdminName", c.getSupportAdminId() == null ? null : names.get(c.getSupportAdminId()));
                row.put("auctionId", c.getAuctionId());
                row.put("orderId", c.getOrderId());
                row.put("contentPreview", StringUtils.abbreviate(c.getComplaintContent(), 120));
                row.put("complaintType", null);
                row.put("status", v.status());
                row.put("createdAt", c.getCreatedAt());
                return row;
            })
            .toList();
        return new PageResponseDTO<>(new ArrayList<>(rows), viewPage.getTotalElements(), viewPage.getPage(), viewPage.getSize());
    }

    /** Nạp tên hiển thị của nhiều người dùng bằng một truy vấn (bỏ qua id null). */
    private Map<Long, String> userNames(Collection<Long> userIds) {
        Set<Long> ids = userIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> names = new HashMap<>();
        if (ids.isEmpty()) {
            return names;
        }
        for (User u : userRepository.findAllById(ids)) {
            names.put(u.getId(), displayName(u));
        }
        return names;
    }

    public Map<String, Object> getComplaintDetail(Long complaintId) {
        Complaint c = findComplaint(complaintId);
        List<Notification> notifications = complaintNotifications(c.getId());
        Dispute dispute = disputeRepository.findTopByComplaintIdOrderByCreatedAtDescIdDesc(c.getId()).orElse(null);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("complaintId", c.getId());
        data.put("complaintType", null);
        data.put("complaintContent", c.getComplaintContent());
        data.put("status", ComplaintStatusResolver.resolve(c, dispute, notifications));
        data.put("createdAt", c.getCreatedAt());

        Map<String, Object> requester = new LinkedHashMap<>();
        userRepository.findById(c.getRequesterId()).ifPresent(u -> {
            requester.put("userId", u.getId());
            requester.put("fullName", displayName(u));
            requester.put("email", u.getEmail());
            requester.put("phone", u.getPhone());
        });
        data.put("requester", requester);
        data.put(
            "supportAdmin",
            c.getSupportAdminId() == null ? null : Map.of("userId", c.getSupportAdminId(), "fullName", userName(c.getSupportAdminId()))
        );

        Parties parties = resolveParties(c);
        Map<String, Object> auction = null;
        if (parties.auction() != null) {
            auction = new LinkedHashMap<>();
            auction.put("auctionId", parties.auction().getId());
            auction.put("status", parties.auction().getStatus());
            auction.put("productInformation", parties.product() == null ? null : parties.product().getProductInformation());
        }
        data.put("auction", auction);
        Map<String, Object> order = null;
        if (parties.order() != null) {
            order = new LinkedHashMap<>();
            order.put("orderId", parties.order().getId());
            order.put("orderStatus", parties.order().getOrderStatus());
            order.put("winningPrice", parties.winningBid() == null ? null : parties.winningBid().getBidAmount());
        }
        data.put("order", order);
        Long counterpartId = counterpartOf(c, parties);
        Map<String, Object> counterpart = null;
        if (counterpartId != null) {
            counterpart = new LinkedHashMap<>();
            counterpart.put("userId", counterpartId);
            counterpart.put("fullName", userName(counterpartId));
            counterpart.put("role", counterpartId.equals(parties.sellerId()) ? "SELLER" : "BUYER");
        }
        data.put("counterpart", counterpart);

        List<Map<String, Object>> responses = new ArrayList<>();
        List<Map<String, Object>> evidenceRequests = new ArrayList<>();
        Map<Long, String> recipientNames = userNames(notifications.stream().map(Notification::getRecipientId).toList());
        for (Notification n : notifications) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("notificationId", n.getId());
            item.put("recipientId", n.getRecipientId());
            item.put("recipientName", n.getRecipientId() == null ? null : recipientNames.get(n.getRecipientId()));
            item.put("content", ComplaintNotificationFormat.stripPrefix(n.getContent()));
            item.put("createdAt", n.getCreatedAt());
            item.put("isRead", Boolean.TRUE.equals(n.getIsRead()));
            if (ComplaintNotificationFormat.TYPE_EVIDENCE_REQUEST.equalsIgnoreCase(n.getNotificationType())) {
                evidenceRequests.add(item);
            } else if (ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE.equalsIgnoreCase(n.getNotificationType())) {
                responses.add(item);
            }
        }
        data.put("responses", responses);
        data.put("evidenceRequests", evidenceRequests);
        data.put("evidences", List.of());
        if (dispute != null) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("disputeId", dispute.getId());
            d.put("resolution", dispute.getResolution());
            d.put("supportAdminName", userName(dispute.getSupportAdminId()));
            d.put("createdAt", dispute.getCreatedAt());
            data.put("dispute", d);
        } else {
            data.put("dispute", null);
        }
        return data;
    }

    // ------------------------------------------------------------------ commands

    @Transactional
    public Map<String, Object> assign(Long complaintId, Long supportAdminId) {
        User me = currentUser();
        Complaint c = findComplaint(complaintId);
        if (isResolved(c)) {
            throw bad("Khiếu nại đã được giải quyết", "complaintresolved");
        }
        Long assignee = supportAdminId == null ? me.getId() : supportAdminId;
        if (supportAdminId != null) {
            User target = userRepository.findById(supportAdminId).orElseThrow(() -> bad("Không tìm thấy quản trị viên", "adminnotfound"));
            boolean isSupport = target
                .getAuthorities()
                .stream()
                .anyMatch(a -> AuthoritiesConstants.SUPPORT_ADMIN.equals(a.getName()));
            if (!isSupport) {
                throw bad("Người được phân công phải là quản trị viên hỗ trợ", "notsupportadmin");
            }
        }
        if (c.getSupportAdminId() != null && !c.getSupportAdminId().equals(assignee)) {
            throw bad("Khiếu nại đã được quản trị viên khác tiếp nhận", "alreadyassigned");
        }
        // UPDATE có điều kiện (support_admin_id IS NULL) để hai quản trị viên không thể cùng tiếp nhận một khiếu nại
        if (complaintRepository.claim(c.getId(), assignee) != 1) {
            throw bad("Khiếu nại đã được quản trị viên khác tiếp nhận", "alreadyassigned");
        }
        // Đồng bộ entity đang quản lý với giá trị vừa ghi (cùng giá trị nên không phát sinh cập nhật khác)
        c.setSupportAdminId(assignee);
        notificationService.notify(
            c.getRequesterId(),
            ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE,
            ComplaintNotificationFormat.format(c.getId(), "Khiếu nại đã được bộ phận hỗ trợ tiếp nhận và đang xử lý.")
        );
        audit(me.getId(), "COMPLAINT_ASSIGN#" + c.getId() + ": " + assignee);
        return result(c);
    }

    @Transactional
    public Map<String, Object> process(Long complaintId, String status, String resolutionNote) {
        User me = currentUser();
        Complaint c = findComplaint(complaintId);
        if (!"RESOLVED".equalsIgnoreCase(StringUtils.trimToEmpty(status))) {
            throw bad("Chỉ hỗ trợ cập nhật trạng thái RESOLVED", "unsupportedstatus");
        }
        requireHandler(c, me);
        if (isResolved(c)) {
            throw bad("Khiếu nại đã được giải quyết", "complaintresolved");
        }
        String note = requireContent(resolutionNote);
        Dispute dispute = new Dispute();
        dispute.setComplaintId(c.getId());
        dispute.setSupportAdminId(me.getId());
        dispute.setResolution(note);
        dispute.setCreatedAt(Instant.now());
        disputeRepository.save(dispute);
        notificationService.notify(
            c.getRequesterId(),
            ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE,
            ComplaintNotificationFormat.format(c.getId(), "Khiếu nại đã được giải quyết: " + note)
        );
        audit(me.getId(), "COMPLAINT_RESOLVE#" + c.getId());
        return result(c);
    }

    @Transactional
    public Map<String, Object> createEvidenceRequest(Long complaintId, List<Long> recipientIds, String content) {
        List<Long> ids = sendToParties(complaintId, recipientIds, content, ComplaintNotificationFormat.TYPE_EVIDENCE_REQUEST);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("notificationIds", ids);
        data.put("complaintStatus", ComplaintStatusResolver.WAITING_EVIDENCE);
        return data;
    }

    @Transactional
    public Map<String, Object> sendResponse(Long complaintId, List<Long> recipientIds, String content) {
        List<Long> ids = sendToParties(complaintId, recipientIds, content, ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE);
        return Map.of("notificationIds", ids);
    }

    // ------------------------------------------------------------------ helpers

    private List<Long> sendToParties(Long complaintId, List<Long> recipientIds, String content, String type) {
        User me = currentUser();
        Complaint c = findComplaint(complaintId);
        requireHandler(c, me);
        if (isResolved(c)) {
            throw bad("Khiếu nại đã được giải quyết", "complaintresolved");
        }
        String text = requireContent(content);
        if (recipientIds == null || recipientIds.isEmpty()) {
            throw bad("Vui lòng chọn người nhận", "norecipient");
        }
        Parties parties = resolveParties(c);
        Set<Long> allowed = new HashSet<>();
        allowed.add(c.getRequesterId());
        Long counterpart = counterpartOf(c, parties);
        if (counterpart != null) {
            allowed.add(counterpart);
        }
        List<Long> ids = new ArrayList<>();
        for (Long recipient : new LinkedHashSet<>(recipientIds)) {
            if (!allowed.contains(recipient)) {
                throw bad("Người nhận phải là người gửi khiếu nại hoặc bên liên quan", "invalidrecipient");
            }
            ids.add(notificationService.notify(recipient, type, ComplaintNotificationFormat.format(c.getId(), text)).getId());
        }
        audit(me.getId(), "COMPLAINT_" + type + "#" + c.getId());
        return ids;
    }

    private void requireHandler(Complaint c, User me) {
        if (c.getSupportAdminId() == null) {
            throw bad("Khiếu nại chưa được tiếp nhận", "notassigned");
        }
        boolean superAdmin = SecurityUtils.hasCurrentUserAnyOfAuthorities(
            AuthoritiesConstants.SUPER_ADMIN,
            AuthoritiesConstants.SYSTEM_ADMIN
        );
        if (!superAdmin && !me.getId().equals(c.getSupportAdminId())) {
            throw new AccessDeniedException("Chỉ quản trị viên đang phụ trách mới được thao tác khiếu nại này");
        }
    }

    private boolean isResolved(Complaint c) {
        return disputeRepository
            .findTopByComplaintIdOrderByCreatedAtDescIdDesc(c.getId())
            .map(d -> StringUtils.isNotBlank(d.getResolution()))
            .orElse(false);
    }

    private Map<String, Object> result(Complaint c) {
        Dispute dispute = disputeRepository.findTopByComplaintIdOrderByCreatedAtDescIdDesc(c.getId()).orElse(null);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("complaintId", c.getId());
        data.put("supportAdminId", c.getSupportAdminId());
        data.put("status", ComplaintStatusResolver.resolve(c, dispute, complaintNotifications(c.getId())));
        return data;
    }

    private List<Notification> complaintNotifications(Long complaintId) {
        return notificationRepository.findByContentStartingWithOrderByCreatedAtAscIdAsc(ComplaintNotificationFormat.prefix(complaintId));
    }

    private List<ComplaintView> loadViews(List<Complaint> complaints) {
        if (complaints.isEmpty()) {
            return List.of();
        }
        Map<Long, Dispute> disputes = new HashMap<>();
        for (Dispute d : disputeRepository.findByComplaintIdInOrderByCreatedAtDescIdDesc(
            complaints.stream().map(Complaint::getId).toList()
        )) {
            disputes.putIfAbsent(d.getComplaintId(), d);
        }
        Map<Long, List<Notification>> notifs = notificationRepository
            .findByContentStartingWithOrderByCreatedAtAscIdAsc(ComplaintNotificationFormat.PREFIX_START)
            .stream()
            .filter(n -> ComplaintNotificationFormat.parseComplaintId(n.getContent()).isPresent())
            .collect(Collectors.groupingBy(n -> ComplaintNotificationFormat.parseComplaintId(n.getContent()).orElseThrow()));
        return complaints
            .stream()
            .map(c -> new ComplaintView(c, ComplaintStatusResolver.resolve(c, disputes.get(c.getId()), notifs.get(c.getId()))))
            .toList();
    }

    private Parties resolveParties(Complaint c) {
        AuctionOrder order = c.getOrderId() == null ? null : auctionOrderRepository.findById(c.getOrderId()).orElse(null);
        Long auctionId = order != null ? order.getAuctionId() : c.getAuctionId();
        Auction auction = auctionId == null ? null : auctionRepository.findById(auctionId).orElse(null);
        Product product = auction == null ? null : productRepository.findById(auction.getProductId()).orElse(null);
        Bid winning =
            auction == null
                ? null
                : auctionResultRepository
                      .findById(auction.getId())
                      .map(AuctionResult::getWinningBidId)
                      .flatMap(bidRepository::findById)
                      .orElse(null);
        return new Parties(order, auction, product, winning);
    }

    private Long counterpartOf(Complaint c, Parties p) {
        Long sellerId = p.sellerId();
        Long buyerId = p.winningBid() == null ? null : p.winningBid().getBidderId();
        if (c.getRequesterId().equals(sellerId)) {
            return buyerId;
        }
        return sellerId;
    }

    private String requireContent(String content) {
        String text = StringUtils.trimToNull(content);
        if (text == null || text.length() < MIN_CONTENT || text.length() > MAX_CONTENT) {
            throw bad("Nội dung phải từ 10 đến 1000 ký tự", "invalidcontent");
        }
        return text;
    }

    private void audit(Long actorId, String action) {
        AuditLog log = new AuditLog();
        log.setActorId(actorId);
        log.setAction(StringUtils.abbreviate(action, 255));
        log.setActionTime(Instant.now());
        auditLogRepository.save(log);
    }

    private Complaint findComplaint(Long id) {
        return complaintRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khiếu nại"));
    }

    private String userName(Long userId) {
        return userId == null ? null : userRepository.findById(userId).map(SupportAdminService::displayName).orElse(null);
    }

    private static String displayName(User u) {
        return StringUtils.isNotBlank(u.getFullName()) ? u.getFullName() : u.getLogin();
    }

    private User currentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
    }

    private static BadRequestServiceException bad(String message, String key) {
        return new BadRequestServiceException(message, ENTITY_NAME, key);
    }

    private static <T> PageResponseDTO<T> paginate(List<T> all, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        int from = safePage * safeSize;
        List<T> slice = from >= all.size() ? List.of() : all.subList(from, Math.min(from + safeSize, all.size()));
        return new PageResponseDTO<>(new ArrayList<>(slice), all.size(), safePage, safeSize);
    }

    private record ComplaintView(Complaint complaint, String status) {}

    private record Parties(AuctionOrder order, Auction auction, Product product, Bid winningBid) {
        Long sellerId() {
            return product == null ? null : product.getSellerId();
        }
    }
}
