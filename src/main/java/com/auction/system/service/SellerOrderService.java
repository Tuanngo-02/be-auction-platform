package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.*;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SellerOrderService {

    private static final String ENTITY_NAME = "order";
    private static final String PAYMENT_STATUS_UNPAID = "UNPAID";

    private final AuctionOrderRepository auctionOrderRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductImageRepository productImageRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final PaymentRepository paymentRepository;
    private final ShipmentRepository shipmentRepository;
    private final AddressRepository addressRepository;
    private final UserRepository userRepository;

    public SellerOrderService(
        AuctionOrderRepository auctionOrderRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        CategoryRepository categoryRepository,
        ProductImageRepository productImageRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        PaymentRepository paymentRepository,
        ShipmentRepository shipmentRepository,
        AddressRepository addressRepository,
        UserRepository userRepository
    ) {
        this.auctionOrderRepository = auctionOrderRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.productImageRepository = productImageRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.paymentRepository = paymentRepository;
        this.shipmentRepository = shipmentRepository;
        this.addressRepository = addressRepository;
        this.userRepository = userRepository;
    }

    public PageResponseDTO<SellerOrderListItemDTO> listMyOrders(
        String orderStatus,
        String paymentStatus,
        String keyword,
        int page,
        int size
    ) {
        User seller = getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        Sort sort = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"));

        Specification<AuctionOrder> spec = buildOrderSpec(seller.getId(), orderStatus, keyword);

        List<AuctionOrder> pageOrders;
        long totalElements;
        Map<Long, String> latestPaymentStatusByOrderId;

        if (StringUtils.isBlank(paymentStatus)) {
            Pageable pageable = PageRequest.of(safePage, safeSize, sort);
            Page<AuctionOrder> orderPage = auctionOrderRepository.findAll(spec, pageable);
            pageOrders = orderPage.getContent();
            totalElements = orderPage.getTotalElements();
            if (pageOrders.isEmpty()) {
                return new PageResponseDTO<>(List.of(), totalElements, safePage, safeSize);
            }
            latestPaymentStatusByOrderId = resolveLatestPaymentStatuses(pageOrders);
        } else {
            String normalizedPaymentFilter = normalizeStatus(paymentStatus);
            List<AuctionOrder> matchingOrders = auctionOrderRepository.findAll(spec, sort);
            if (matchingOrders.isEmpty()) {
                return new PageResponseDTO<>(List.of(), 0L, safePage, safeSize);
            }
            Map<Long, String> allPaymentStatuses = resolveLatestPaymentStatuses(matchingOrders);
            List<AuctionOrder> filtered = matchingOrders
                .stream()
                .filter(order ->
                    normalizedPaymentFilter.equals(normalizeStatus(allPaymentStatuses.getOrDefault(order.getId(), PAYMENT_STATUS_UNPAID)))
                )
                .toList();
            totalElements = filtered.size();
            int fromIndex = safePage * safeSize;
            if (fromIndex >= filtered.size()) {
                return new PageResponseDTO<>(List.of(), totalElements, safePage, safeSize);
            }
            pageOrders = filtered.subList(fromIndex, Math.min(fromIndex + safeSize, filtered.size()));
            latestPaymentStatusByOrderId = allPaymentStatuses;
        }

        Set<Long> auctionIds = pageOrders.stream().map(AuctionOrder::getAuctionId).collect(Collectors.toSet());
        Map<Long, Auction> auctionById = auctionRepository
            .findAllById(auctionIds)
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));

        Set<Long> productIds = auctionById.values().stream().map(Auction::getProductId).collect(Collectors.toSet());
        Map<Long, Product> productById = productRepository
            .findAllById(productIds)
            .stream()
            .collect(Collectors.toMap(Product::getId, Function.identity()));

        Map<Long, String> thumbnailByProductId = new HashMap<>();
        if (!productIds.isEmpty()) {
            for (ProductImage image : productImageRepository.findByProductIdInOrderByIdAsc(productIds)) {
                thumbnailByProductId.putIfAbsent(image.getProductId(), image.getImageUrl());
            }
        }

        Map<Long, AuctionResult> resultByAuctionId = auctionResultRepository
            .findAllById(auctionIds)
            .stream()
            .collect(Collectors.toMap(AuctionResult::getAuctionId, Function.identity()));

        Set<Long> winningBidIds = resultByAuctionId
            .values()
            .stream()
            .map(AuctionResult::getWinningBidId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

        Map<Long, Bid> winningBidById = winningBidIds.isEmpty()
            ? Map.of()
            : bidRepository.findAllById(winningBidIds).stream().collect(Collectors.toMap(Bid::getId, Function.identity()));

        List<SellerOrderListItemDTO> items = pageOrders
            .stream()
            .map(order -> {
                Auction auction = auctionById.get(order.getAuctionId());
                Product product = auction != null ? productById.get(auction.getProductId()) : null;
                AuctionResult result = resultByAuctionId.get(order.getAuctionId());
                Bid winningBid = result != null && result.getWinningBidId() != null ? winningBidById.get(result.getWinningBidId()) : null;

                SellerOrderListItemDTO dto = new SellerOrderListItemDTO();
                dto.setOrderId(order.getId());
                dto.setAuctionId(order.getAuctionId());
                dto.setProductId(product != null ? product.getId() : null);
                dto.setProductInformation(product != null ? product.getProductInformation() : null);
                dto.setThumbnailUrl(product != null ? thumbnailByProductId.get(product.getId()) : null);
                dto.setWinningPrice(winningBid != null ? winningBid.getBidAmount() : null);
                dto.setBuyerAlias(winningBid != null ? SellerAuctionService.formatBidderAlias(winningBid.getBidderId()) : null);
                dto.setOrderStatus(order.getOrderStatus());
                dto.setPaymentStatus(latestPaymentStatusByOrderId.getOrDefault(order.getId(), PAYMENT_STATUS_UNPAID));
                dto.setCreatedAt(order.getCreatedAt());
                return dto;
            })
            .toList();

        return new PageResponseDTO<>(items, totalElements, safePage, safeSize);
    }

    public SellerOrderDetailDTO getOrderDetail(Long orderId) {
        User seller = getCurrentUser();
        AuctionOrder order = auctionOrderRepository
            .findById(orderId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy đơn hàng"));

        Auction auction = auctionRepository
            .findById(order.getAuctionId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá của đơn hàng"));

        Product product = productRepository
            .findById(auction.getProductId())
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm của đơn hàng"));

        if (!product.getSellerId().equals(seller.getId())) {
            throw new AccessDeniedException("Bạn không có quyền xem đơn hàng này");
        }

        AuctionResult result = auctionResultRepository.findById(auction.getId()).orElse(null);
        Bid winningBid =
            result != null && result.getWinningBidId() != null ? bidRepository.findById(result.getWinningBidId()).orElse(null) : null;

        String categoryName = categoryRepository.findById(product.getCategoryId()).map(Category::getCategoryName).orElse(null);
        List<SellerAuctionProductImageDTO> images = productImageRepository
            .findByProductIdOrderByIdAsc(product.getId())
            .stream()
            .map(img -> new SellerAuctionProductImageDTO(img.getId(), img.getImageUrl()))
            .toList();

        SellerOrderProductDTO productDTO = new SellerOrderProductDTO();
        productDTO.setProductId(product.getId());
        productDTO.setProductInformation(product.getProductInformation());
        productDTO.setCategoryName(categoryName);
        productDTO.setCondition(product.getCondition());
        productDTO.setImages(images);

        SellerOrderBuyerDTO buyerDTO = new SellerOrderBuyerDTO(
            winningBid != null ? SellerAuctionService.formatBidderAlias(winningBid.getBidderId()) : null
        );

        SellerOrderShippingAddressDTO shippingAddressDTO =
            order.getAddressId() == null
                ? null
                : addressRepository
                      .findById(order.getAddressId())
                      .map(addr -> new SellerOrderShippingAddressDTO(addr.getAddressText()))
                      .orElse(null);

        List<Payment> paymentsDesc = paymentRepository.findByOrderIdOrderByCreatedAtDescIdDesc(order.getId());
        String derivedPaymentStatus = paymentsDesc.isEmpty() ? PAYMENT_STATUS_UNPAID : paymentsDesc.get(0).getPaymentStatus();
        List<SellerOrderPaymentDTO> paymentDTOs = paymentsDesc
            .stream()
            .map(p -> new SellerOrderPaymentDTO(p.getId(), p.getAmount(), p.getPaymentStatus(), p.getCreatedAt()))
            .toList();

        Shipment shipment = shipmentRepository.findTopByOrderIdOrderByUpdatedAtDescIdDesc(order.getId()).orElse(null);
        SellerOrderShipmentDTO shipmentDTO =
            shipment != null ? new SellerOrderShipmentDTO(shipment.getId(), shipment.getDeliveryStatus(), shipment.getUpdatedAt()) : null;

        List<SellerOrderTimelineItemDTO> timeline = buildTimeline(order, paymentsDesc, shipment);

        SellerOrderDetailDTO dto = new SellerOrderDetailDTO();
        dto.setOrderId(order.getId());
        dto.setAuctionId(order.getAuctionId());
        dto.setOrderStatus(order.getOrderStatus());
        dto.setPaymentStatus(derivedPaymentStatus);
        dto.setCreatedAt(order.getCreatedAt());
        dto.setWinningPrice(winningBid != null ? winningBid.getBidAmount() : null);
        dto.setProduct(productDTO);
        dto.setBuyer(buyerDTO);
        dto.setShippingAddress(shippingAddressDTO);
        dto.setPayments(paymentDTOs);
        dto.setShipment(shipmentDTO);
        dto.setTimeline(timeline);
        return dto;
    }

    private Specification<AuctionOrder> buildOrderSpec(Long sellerId, String orderStatus, String keyword) {
        return (root, query, cb) -> {
            Join<AuctionOrder, Auction> auctionJoin = root.join("auction");
            Join<Auction, Product> productJoin = auctionJoin.join("product");
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(productJoin.get("sellerId"), sellerId));

            if (StringUtils.isNotBlank(orderStatus)) {
                String normalizedOrderStatus = normalizeStatus(orderStatus);
                predicates.add(cb.equal(cb.upper(root.<String>get("orderStatus")), normalizedOrderStatus));
            }
            if (StringUtils.isNotBlank(keyword)) {
                String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.like(cb.lower(productJoin.<String>get("productInformation")), pattern));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private Map<Long, String> resolveLatestPaymentStatuses(List<AuctionOrder> orders) {
        List<Long> orderIds = orders.stream().map(AuctionOrder::getId).toList();
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> latestStatusByOrderId = new HashMap<>();
        for (Payment payment : paymentRepository.findByOrderIdInOrderByCreatedAtDescIdDesc(orderIds)) {
            latestStatusByOrderId.putIfAbsent(payment.getOrderId(), payment.getPaymentStatus());
        }
        return latestStatusByOrderId;
    }

    private List<SellerOrderTimelineItemDTO> buildTimeline(AuctionOrder order, List<Payment> paymentsDesc, Shipment shipment) {
        List<SellerOrderTimelineItemDTO> timeline = new ArrayList<>();
        if (order.getCreatedAt() != null) {
            timeline.add(new SellerOrderTimelineItemDTO("ORDER_CREATED", order.getCreatedAt()));
        }
        List<Payment> paymentsAsc = new ArrayList<>(paymentsDesc);
        Collections.reverse(paymentsAsc);
        for (Payment payment : paymentsAsc) {
            if (payment.getCreatedAt() != null) {
                timeline.add(
                    new SellerOrderTimelineItemDTO("PAYMENT_" + normalizeStatus(payment.getPaymentStatus()), payment.getCreatedAt())
                );
            }
        }
        if (shipment != null && shipment.getUpdatedAt() != null) {
            timeline.add(
                new SellerOrderTimelineItemDTO("SHIPMENT_" + normalizeStatus(shipment.getDeliveryStatus()), shipment.getUpdatedAt())
            );
        }
        timeline.sort(Comparator.comparing(SellerOrderTimelineItemDTO::getTime));
        return timeline;
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản người dùng không tồn tại", ENTITY_NAME, "usernotfound"));
    }

    private String normalizeStatus(String status) {
        return status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
    }
}
