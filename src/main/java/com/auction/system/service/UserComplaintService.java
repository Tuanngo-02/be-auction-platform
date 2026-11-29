package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.*;
import java.time.Instant;
import java.util.*;
import org.apache.commons.lang3.StringUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class UserComplaintService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_RESOLVED = "RESOLVED";

    private static final String ENTITY_NAME = "complaint";
    private static final int CONTENT_MIN_LENGTH = 10;
    private static final int CONTENT_MAX_LENGTH = 1000;
    private static final int PREVIEW_MAX_LENGTH = 120;
    private static final Set<String> ALLOWED_COMPLAINT_TYPES = Set.of("GENERAL", "ORDER_CANCEL", "ORDER_INCIDENT", "SHIPMENT_INCIDENT");

    private final ComplaintRepository complaintRepository;
    private final DisputeRepository disputeRepository;
    private final NotificationRepository notificationRepository;
    private final AuctionOrderRepository auctionOrderRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final AuctionParticipationRepository auctionParticipationRepository;
    private final UserRepository userRepository;

    public UserComplaintService(
        ComplaintRepository complaintRepository,
        DisputeRepository disputeRepository,
        NotificationRepository notificationRepository,
        AuctionOrderRepository auctionOrderRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        AuctionParticipationRepository auctionParticipationRepository,
        UserRepository userRepository
    ) {
        this.complaintRepository = complaintRepository;
        this.disputeRepository = disputeRepository;
        this.notificationRepository = notificationRepository;
        this.auctionOrderRepository = auctionOrderRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.auctionParticipationRepository = auctionParticipationRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public ComplaintCreatedDTO createComplaint(ComplaintCreateRequestDTO req) {
        if (req == null) {
            throw new BadRequestServiceException("Dữ liệu khiếu nại không hợp lệ", ENTITY_NAME, "invalidrequest");
        }
        String normalizedType = normalizeUpper(req.getComplaintType());
        if (!ALLOWED_COMPLAINT_TYPES.contains(normalizedType)) {
            throw new BadRequestServiceException(
                "Loại khiếu nại không hợp lệ. Chỉ chấp nhận: GENERAL, ORDER_CANCEL, ORDER_INCIDENT, SHIPMENT_INCIDENT",
                ENTITY_NAME,
                "invalidcomplainttype"
            );
        }

        String trimmedContent = req.getComplaintContent() == null ? "" : req.getComplaintContent().trim();
        if (trimmedContent.length() < CONTENT_MIN_LENGTH || trimmedContent.length() > CONTENT_MAX_LENGTH) {
            throw new BadRequestServiceException("Nội dung khiếu nại phải từ 10 đến 1000 ký tự", ENTITY_NAME, "invalidcontentlength");
        }

        User currentUser = getCurrentUser();
        Long userId = currentUser.getId();

        if (req.getOrderId() != null) {
            AuctionOrder order = auctionOrderRepository
                .findById(req.getOrderId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng"));

            if (req.getAuctionId() != null && !order.getAuctionId().equals(req.getAuctionId())) {
                throw new BadRequestServiceException("Phiên đấu giá không khớp với đơn hàng đã chọn", ENTITY_NAME, "orderauctionmismatch");
            }

            validateOrderParticipant(order, userId);
        }

        if (req.getAuctionId() != null) {
            Auction auction = auctionRepository
                .findById(req.getAuctionId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));

            validateAuctionParticipant(auction, userId);
        }

        Complaint complaint = new Complaint();
        complaint.setRequesterId(userId);
        complaint.setSupportAdminId(null);
        complaint.setAuctionId(req.getAuctionId());
        complaint.setOrderId(req.getOrderId());
        complaint.setComplaintContent(trimmedContent);
        complaint.setCreatedAt(Instant.now());

        Complaint saved = complaintRepository.save(complaint);
        return new ComplaintCreatedDTO(saved.getId(), STATUS_PENDING);
    }

    public PageResponseDTO<ComplaintListItemDTO> listMyComplaints(String status, int page, int size) {
        User currentUser = getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);

        List<Complaint> allComplaints = complaintRepository.findByRequesterIdOrderByCreatedAtDescIdDesc(currentUser.getId());
        if (allComplaints.isEmpty()) {
            return new PageResponseDTO<>(List.of(), 0L, safePage, safeSize);
        }

        List<Long> complaintIds = allComplaints.stream().map(Complaint::getId).toList();
        Map<Long, Dispute> latestDisputeByComplaintId = new HashMap<>();
        for (Dispute dispute : disputeRepository.findByComplaintIdInOrderByCreatedAtDescIdDesc(complaintIds)) {
            latestDisputeByComplaintId.putIfAbsent(dispute.getComplaintId(), dispute);
        }

        String normalizedFilter = StringUtils.isBlank(status) ? null : normalizeUpper(status);
        List<Notification> userComplaintNotifications =
            notificationRepository.findByRecipientIdAndContentStartingWithOrderByCreatedAtAscIdAsc(
                currentUser.getId(),
                ComplaintNotificationFormat.PREFIX_START
            );
        List<ComplaintWithStatus> filtered = new ArrayList<>();
        for (Complaint complaint : allComplaints) {
            String derivedStatus = ComplaintStatusResolver.resolve(
                complaint,
                latestDisputeByComplaintId.get(complaint.getId()),
                userComplaintNotifications
            );
            if (normalizedFilter == null || normalizedFilter.equals(derivedStatus)) {
                filtered.add(new ComplaintWithStatus(complaint, derivedStatus));
            }
        }

        long totalElements = filtered.size();
        int fromIndex = safePage * safeSize;
        if (fromIndex >= filtered.size()) {
            return new PageResponseDTO<>(List.of(), totalElements, safePage, safeSize);
        }
        List<ComplaintWithStatus> pageSlice = filtered.subList(fromIndex, Math.min(fromIndex + safeSize, filtered.size()));

        Set<Long> unreadComplaintIds = new HashSet<>();
        List<Notification> unreadPrefixed = notificationRepository.findByRecipientIdAndIsReadFalseAndContentStartingWith(
            currentUser.getId(),
            ComplaintNotificationFormat.PREFIX_START
        );
        for (Notification notification : unreadPrefixed) {
            ComplaintNotificationFormat.parseComplaintId(notification.getContent()).ifPresent(unreadComplaintIds::add);
        }

        List<ComplaintListItemDTO> items = pageSlice
            .stream()
            .map(entry -> {
                Complaint c = entry.complaint();
                ComplaintListItemDTO dto = new ComplaintListItemDTO();
                dto.setComplaintId(c.getId());
                dto.setComplaintType(null);
                dto.setAuctionId(c.getAuctionId());
                dto.setOrderId(c.getOrderId());
                dto.setContentPreview(buildContentPreview(c.getComplaintContent()));
                dto.setStatus(entry.status());
                dto.setHasNewResponse(unreadComplaintIds.contains(c.getId()));
                dto.setCreatedAt(c.getCreatedAt());
                return dto;
            })
            .toList();

        return new PageResponseDTO<>(items, totalElements, safePage, safeSize);
    }

    public ComplaintDetailDTO getComplaintDetail(Long complaintId) {
        User currentUser = getCurrentUser();
        Complaint complaint = complaintRepository
            .findById(complaintId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khiếu nại"));

        if (!complaint.getRequesterId().equals(currentUser.getId())) {
            throw new AccessDeniedException("Bạn không có quyền xem khiếu nại này");
        }

        Dispute dispute = disputeRepository.findTopByComplaintIdOrderByCreatedAtDescIdDesc(complaintId).orElse(null);

        String prefix = ComplaintNotificationFormat.prefix(complaintId);
        List<Notification> relatedNotifications = notificationRepository.findByRecipientIdAndContentStartingWithOrderByCreatedAtAscIdAsc(
            currentUser.getId(),
            prefix
        );
        String derivedStatus = ComplaintStatusResolver.resolve(complaint, dispute, relatedNotifications);

        List<ComplaintNotificationItemDTO> responses = new ArrayList<>();
        List<ComplaintNotificationItemDTO> evidenceRequests = new ArrayList<>();
        for (Notification notification : relatedNotifications) {
            ComplaintNotificationItemDTO item = new ComplaintNotificationItemDTO(
                notification.getId(),
                notification.getNotificationType(),
                ComplaintNotificationFormat.stripPrefix(notification.getContent()),
                Boolean.TRUE.equals(notification.getIsRead()),
                notification.getCreatedAt()
            );
            if (ComplaintNotificationFormat.TYPE_SUPPORT_RESPONSE.equalsIgnoreCase(notification.getNotificationType())) {
                responses.add(item);
            } else if (ComplaintNotificationFormat.TYPE_EVIDENCE_REQUEST.equalsIgnoreCase(notification.getNotificationType())) {
                evidenceRequests.add(item);
            }
        }

        ComplaintDetailDTO dto = new ComplaintDetailDTO();
        dto.setComplaintId(complaint.getId());
        dto.setComplaintType(null);
        dto.setComplaintContent(complaint.getComplaintContent());
        dto.setAuctionId(complaint.getAuctionId());
        dto.setOrderId(complaint.getOrderId());
        dto.setStatus(derivedStatus);
        dto.setCreatedAt(complaint.getCreatedAt());
        dto.setSupportAdminAssigned(complaint.getSupportAdminId() != null);
        dto.setResponses(responses);
        dto.setEvidenceRequests(evidenceRequests);
        dto.setEvidences(List.of());
        dto.setDispute(dispute != null ? new ComplaintDisputeDTO(dispute.getId(), dispute.getResolution(), dispute.getCreatedAt()) : null);
        return dto;
    }

    public static String deriveStatus(Complaint complaint, Dispute dispute) {
        return ComplaintStatusResolver.resolve(complaint, dispute, List.of());
    }

    private void validateOrderParticipant(AuctionOrder order, Long userId) {
        Auction auction = auctionRepository
            .findById(order.getAuctionId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá của đơn hàng"));
        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của đơn hàng"));

        Long sellerId = product.getSellerId();
        Long buyerId = auctionResultRepository
            .findById(auction.getId())
            .map(AuctionResult::getWinningBidId)
            .flatMap(bidRepository::findById)
            .map(Bid::getBidderId)
            .orElse(null);

        if (!userId.equals(sellerId) && !userId.equals(buyerId)) {
            throw new AccessDeniedException("Bạn không phải bên liên quan của đơn hàng này");
        }
    }

    private void validateAuctionParticipant(Auction auction, Long userId) {
        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của phiên đấu giá"));

        boolean isSeller = userId.equals(product.getSellerId());
        boolean hasBid = bidRepository.existsByAuctionIdAndBidderId(auction.getId(), userId);
        boolean hasParticipated = auctionParticipationRepository.existsByAuctionIdAndBidderId(auction.getId(), userId);

        if (!isSeller && !hasBid && !hasParticipated) {
            throw new AccessDeniedException("Bạn không phải bên liên quan của phiên đấu giá này");
        }
    }

    private String buildContentPreview(String content) {
        if (content == null || content.length() <= PREVIEW_MAX_LENGTH) {
            return content;
        }
        return content.substring(0, PREVIEW_MAX_LENGTH - 3) + "...";
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản người dùng không tồn tại", ENTITY_NAME, "usernotfound"));
    }

    private String normalizeUpper(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }

    private record ComplaintWithStatus(Complaint complaint, String status) {}
}
