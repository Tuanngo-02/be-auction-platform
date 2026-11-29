package com.auction.system.service;

import com.auction.system.domain.*;
import com.auction.system.domain.enumeration.ProductCondition;
import com.auction.system.repository.*;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.*;
import java.time.Instant;
import java.util.*;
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
@Transactional
public class SellerProductService {

    private static final String ENTITY_NAME = "product";
    private static final int MIN_INFO_LENGTH = 5;
    private static final int MAX_INFO_LENGTH = 2000;
    private static final int MAX_IMAGE_URL_LENGTH = 512;
    private static final Set<String> EDITABLE_STATUSES = Set.of("PENDING", "REJECTED", "WAITING_SUPPLEMENT", "AI_CHECKING");
    private static final Set<String> RESUBMITTABLE_STATUSES = Set.of("REJECTED", "WAITING_SUPPLEMENT");

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductImageRepository productImageRepository;
    private final ImageAnalysisRepository imageAnalysisRepository;
    private final ProductModerationRepository productModerationRepository;
    private final AuctionRepository auctionRepository;
    private final UserRepository userRepository;
    private final AiImageCheckService aiImageCheckService;

    public SellerProductService(
        ProductRepository productRepository,
        CategoryRepository categoryRepository,
        ProductImageRepository productImageRepository,
        ImageAnalysisRepository imageAnalysisRepository,
        ProductModerationRepository productModerationRepository,
        AuctionRepository auctionRepository,
        UserRepository userRepository,
        AiImageCheckService aiImageCheckService
    ) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.productImageRepository = productImageRepository;
        this.imageAnalysisRepository = imageAnalysisRepository;
        this.productModerationRepository = productModerationRepository;
        this.auctionRepository = auctionRepository;
        this.userRepository = userRepository;
        this.aiImageCheckService = aiImageCheckService;
    }

    @Transactional(readOnly = true)
    public PageResponseDTO<SellerProductListItemDTO> listMyProducts(
        String keyword,
        Long categoryId,
        String approvalStatus,
        int page,
        int size
    ) {
        User seller = getCurrentSeller();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        Pageable pageable = PageRequest.of(
            safePage,
            safeSize,
            Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))
        );

        Specification<Product> spec = (root, query, cb) -> cb.equal(root.get("sellerId"), seller.getId());
        if (StringUtils.isNotBlank(keyword)) {
            String pattern = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
            spec = spec.and((root, query, cb) -> cb.like(cb.lower(root.<String>get("productInformation")), pattern));
        }
        if (categoryId != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("categoryId"), categoryId));
        }
        if (StringUtils.isNotBlank(approvalStatus)) {
            String normalizedStatus = approvalStatus.trim().toUpperCase(Locale.ROOT);
            spec = spec.and((root, query, cb) -> cb.equal(cb.upper(root.<String>get("approvalStatus")), normalizedStatus));
        }

        Page<Product> productPage = productRepository.findAll(spec, pageable);
        List<Product> products = productPage.getContent();
        if (products.isEmpty()) {
            return new PageResponseDTO<>(List.of(), productPage.getTotalElements(), safePage, safeSize);
        }

        List<Long> productIds = products.stream().map(Product::getId).toList();
        Set<Long> categoryIds = products.stream().map(Product::getCategoryId).collect(Collectors.toSet());

        Map<Long, String> categoryNameById = categoryRepository
            .findAllById(categoryIds)
            .stream()
            .collect(Collectors.toMap(Category::getId, Category::getCategoryName));

        List<ProductImage> allImages = productImageRepository.findByProductIdInOrderByIdAsc(productIds);
        Map<Long, List<ProductImage>> imagesByProductId = allImages
            .stream()
            .collect(Collectors.groupingBy(ProductImage::getProductId, LinkedHashMap::new, Collectors.toList()));

        Map<Long, ImageAnalysis> latestAnalysisByImageId = loadLatestAnalysisByImageId(allImages);

        // Phiên mới nhất (id lớn nhất) của mỗi sản phẩm, lấy một lần cho cả trang
        Map<Long, Auction> latestAuctionByProductId = auctionRepository
            .findByProductIdIn(productIds)
            .stream()
            .collect(Collectors.toMap(Auction::getProductId, a -> a, (a, b) -> a.getId() > b.getId() ? a : b));

        List<SellerProductListItemDTO> items = products
            .stream()
            .map(product -> {
                List<ProductImage> productImages = imagesByProductId.getOrDefault(product.getId(), List.of());
                SellerProductListItemDTO item = new SellerProductListItemDTO();
                item.setProductId(product.getId());
                item.setProductInformation(product.getProductInformation());
                item.setThumbnailUrl(productImages.isEmpty() ? null : productImages.get(0).getImageUrl());
                item.setCategoryId(product.getCategoryId());
                item.setCategoryName(categoryNameById.get(product.getCategoryId()));
                item.setCondition(product.getCondition());
                item.setAiCheckStatus(aiImageCheckService.computeAiCheckStatus(productImages, latestAnalysisByImageId));
                item.setApprovalStatus(product.getApprovalStatus());
                item.setCreatedAt(product.getCreatedAt());
                item.setImageCount(productImages.size());
                Auction latestAuction = latestAuctionByProductId.get(product.getId());
                if (latestAuction != null) {
                    item.setAuctionId(latestAuction.getId());
                    // Dữ liệu seed cũ dùng ENDED cho phiên đã kết thúc
                    item.setAuctionStatus("ENDED".equals(latestAuction.getStatus()) ? "FINISHED" : latestAuction.getStatus());
                }
                return item;
            })
            .toList();

        return new PageResponseDTO<>(items, productPage.getTotalElements(), safePage, safeSize);
    }

    public SellerProductStatusDTO createProduct(SellerProductRequestDTO req) {
        User seller = getCurrentSeller();
        String trimmedInfo = validateProductInformation(req.getProductInformation());
        validateCategoryExists(req.getCategoryId());
        ProductCondition condition = validateCondition(req.getCondition());
        List<String> normalizedUrls = validateImageUrls(req.getImageUrls());

        Product product = new Product();
        product.setSellerId(seller.getId());
        product.setCategoryId(req.getCategoryId());
        product.setProductInformation(trimmedInfo);
        product.setCondition(condition.name());
        product.setApprovalStatus("PENDING");
        product.setCreatedAt(Instant.now());
        Product savedProduct = productRepository.save(product);

        List<ProductImage> savedImages = saveNewImagesAndAnalyze(savedProduct.getId(), normalizedUrls);
        if (!savedImages.isEmpty()) {
            Map<Long, ImageAnalysis> latestAnalyses = loadLatestAnalysisByImageId(savedImages);
            String aiStatus = aiImageCheckService.computeAiCheckStatus(savedImages, latestAnalyses);
            applyApprovalStatusFromAiCheck(savedProduct, aiStatus);
            savedProduct = productRepository.save(savedProduct);
        }

        return new SellerProductStatusDTO(savedProduct.getId(), savedProduct.getApprovalStatus());
    }

    @Transactional(readOnly = true)
    public SellerProductDetailDTO getProductDetail(Long productId) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());

        String categoryName = categoryRepository.findById(product.getCategoryId()).map(Category::getCategoryName).orElse(null);
        List<ProductImage> images = productImageRepository.findByProductIdOrderByIdAsc(productId);
        Map<Long, ImageAnalysis> latestAnalysisByImageId = loadLatestAnalysisByImageId(images);
        String aiCheckStatus = aiImageCheckService.computeAiCheckStatus(images, latestAnalysisByImageId);

        List<ProductImageDTO> imageDTOs = images
            .stream()
            .map(img -> {
                ImageAnalysis analysis = latestAnalysisByImageId.get(img.getId());
                return new ProductImageDTO(img.getId(), img.getImageUrl(), analysis != null ? analysis.getIsAiGenerated() : null);
            })
            .toList();

        ProductModerationDTO latestModeration = productModerationRepository
            .findTopByProductIdOrderByCreatedAtDescIdDesc(productId)
            .map(mod -> new ProductModerationDTO(mod.getDecision(), mod.getNote(), mod.getCreatedAt(), mod.getAdminId()))
            .orElse(null);

        Long linkedAuctionId = auctionRepository.findTopByProductIdOrderByIdDesc(productId).map(Auction::getId).orElse(null);

        boolean canEdit = EDITABLE_STATUSES.contains(product.getApprovalStatus()) && linkedAuctionId == null;
        boolean canResubmit = RESUBMITTABLE_STATUSES.contains(product.getApprovalStatus());

        SellerProductDetailDTO dto = new SellerProductDetailDTO();
        dto.setProductId(product.getId());
        dto.setProductInformation(product.getProductInformation());
        dto.setCategoryId(product.getCategoryId());
        dto.setCategoryName(categoryName);
        dto.setCondition(product.getCondition());
        dto.setCreatedAt(product.getCreatedAt());
        dto.setAiCheckStatus(aiCheckStatus);
        dto.setImages(imageDTOs);
        dto.setApprovalStatus(product.getApprovalStatus());
        dto.setLatestModeration(latestModeration);
        dto.setCanEdit(canEdit);
        dto.setCanResubmit(canResubmit);
        dto.setLinkedAuctionId(linkedAuctionId);
        return dto;
    }

    public SellerProductStatusDTO updateProduct(Long productId, SellerProductRequestDTO req) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());

        if (auctionRepository.existsByProductId(productId)) {
            throw new BadRequestServiceException("Không thể sửa sản phẩm đã gắn phiên đấu giá", ENTITY_NAME, "productlinkedauction");
        }
        if (!EDITABLE_STATUSES.contains(product.getApprovalStatus())) {
            throw new BadRequestServiceException(
                "Không thể sửa sản phẩm ở trạng thái " + product.getApprovalStatus(),
                ENTITY_NAME,
                "productnoteditable"
            );
        }

        String trimmedInfo = validateProductInformation(req.getProductInformation());
        validateCategoryExists(req.getCategoryId());
        ProductCondition condition = validateCondition(req.getCondition());
        List<String> normalizedUrls = validateImageUrls(req.getImageUrls());

        product.setProductInformation(trimmedInfo);
        product.setCategoryId(req.getCategoryId());
        product.setCondition(condition.name());

        saveNewImagesAndAnalyze(product.getId(), normalizedUrls);

        List<ProductImage> allImages = productImageRepository.findByProductIdOrderByIdAsc(product.getId());
        Map<Long, ImageAnalysis> latestAnalyses = loadLatestAnalysisByImageId(allImages);
        String aiStatus = aiImageCheckService.computeAiCheckStatus(allImages, latestAnalyses);
        applyApprovalStatusFromAiCheck(product, aiStatus);

        Product saved = productRepository.save(product);
        return new SellerProductStatusDTO(saved.getId(), saved.getApprovalStatus());
    }

    public void deleteProductImage(Long productId, Long imageId) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());

        if (auctionRepository.existsByProductId(productId)) {
            throw new BadRequestServiceException(
                "Không thể xóa ảnh của sản phẩm đã gắn phiên đấu giá",
                ENTITY_NAME,
                "productlinkedauction"
            );
        }
        if (!EDITABLE_STATUSES.contains(product.getApprovalStatus())) {
            throw new BadRequestServiceException(
                "Không thể xóa ảnh của sản phẩm ở trạng thái " + product.getApprovalStatus(),
                ENTITY_NAME,
                "productnoteditable"
            );
        }

        ProductImage image = productImageRepository
            .findByIdAndProductId(imageId, productId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ảnh sản phẩm"));

        imageAnalysisRepository.deleteByImageId(image.getId());
        imageAnalysisRepository.flush();
        productImageRepository.delete(image);
    }

    public void deleteProduct(Long productId) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());

        if (auctionRepository.existsByProductId(productId)) {
            throw new BadRequestServiceException("Không thể xóa sản phẩm đã gắn phiên đấu giá", ENTITY_NAME, "productlinkedauction");
        }

        List<ProductImage> images = productImageRepository.findByProductIdOrderByIdAsc(productId);
        if (!images.isEmpty()) {
            List<Long> imageIds = images.stream().map(ProductImage::getId).toList();
            imageAnalysisRepository.deleteByImageIdIn(imageIds);
            imageAnalysisRepository.flush();
            productImageRepository.deleteByProductId(productId);
            productImageRepository.flush();
        }
        productModerationRepository.deleteByProductId(productId);
        productModerationRepository.flush();
        productRepository.delete(product);
    }

    public SellerProductStatusDTO resubmitProduct(Long productId, ResubmitProductRequestDTO req) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());

        if (!RESUBMITTABLE_STATUSES.contains(product.getApprovalStatus())) {
            throw new BadRequestServiceException(
                "Chỉ có thể gửi lại kiểm duyệt sản phẩm đang bị từ chối hoặc yêu cầu bổ sung",
                ENTITY_NAME,
                "cannotresubmit"
            );
        }

        // Bảng product không có cột lưu ghi chú resubmit từ seller; bỏ qua req.getNote() và giữ nguyên lịch sử product_moderation
        product.setApprovalStatus("PENDING");
        Product saved = productRepository.save(product);
        return new SellerProductStatusDTO(saved.getId(), saved.getApprovalStatus());
    }

    private List<ProductImage> saveNewImagesAndAnalyze(Long productId, List<String> imageUrls) {
        List<ProductImage> savedImages = new ArrayList<>();
        for (String url : imageUrls) {
            ProductImage image = new ProductImage();
            image.setProductId(productId);
            image.setImageUrl(url);
            ProductImage savedImage = productImageRepository.save(image);
            aiImageCheckService.analyzeImage(savedImage);
            savedImages.add(savedImage);
        }
        return savedImages;
    }

    private void applyApprovalStatusFromAiCheck(Product product, String aiStatus) {
        if (AiImageCheckService.STATUS_PASSED.equals(aiStatus)) {
            product.setApprovalStatus("PENDING");
        } else if (AiImageCheckService.STATUS_FAILED.equals(aiStatus)) {
            product.setApprovalStatus("REJECTED");
        }
    }

    private Map<Long, ImageAnalysis> loadLatestAnalysisByImageId(List<ProductImage> images) {
        if (images == null || images.isEmpty()) {
            return Map.of();
        }
        List<Long> imageIds = images.stream().map(ProductImage::getId).toList();
        List<ImageAnalysis> analyses = imageAnalysisRepository.findByImageIdInOrderByAnalyzedAtDescIdDesc(imageIds);
        Map<Long, ImageAnalysis> latestByImageId = new HashMap<>();
        for (ImageAnalysis analysis : analyses) {
            latestByImageId.putIfAbsent(analysis.getImageId(), analysis);
        }
        return latestByImageId;
    }

    private Product getOwnedProduct(Long productId, Long sellerId) {
        Product product = productRepository.findById(productId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm"));
        if (!product.getSellerId().equals(sellerId)) {
            throw new AccessDeniedException("Bạn không có quyền thao tác trên sản phẩm này");
        }
        return product;
    }

    private String validateProductInformation(String info) {
        if (StringUtils.isBlank(info)) {
            throw new BadRequestServiceException("Thông tin sản phẩm không được để trống", ENTITY_NAME, "invalidinfo");
        }
        String trimmed = info.trim();
        if (trimmed.length() < MIN_INFO_LENGTH || trimmed.length() > MAX_INFO_LENGTH) {
            throw new BadRequestServiceException("Thông tin sản phẩm phải có độ dài từ 5 đến 2000 ký tự", ENTITY_NAME, "invalidinfolength");
        }
        return trimmed;
    }

    private void validateCategoryExists(Long categoryId) {
        if (categoryId == null || !categoryRepository.existsById(categoryId)) {
            throw new BadRequestServiceException("Danh mục sản phẩm không tồn tại", ENTITY_NAME, "categorynotfound");
        }
    }

    private ProductCondition validateCondition(String conditionCode) {
        return ProductCondition.fromCode(conditionCode).orElseThrow(() ->
            new BadRequestServiceException(
                "Tình trạng sản phẩm không hợp lệ. Chỉ chấp nhận NEW, LIKE_NEW, USED hoặc DAMAGED",
                ENTITY_NAME,
                "invalidcondition"
            )
        );
    }

    private List<String> validateImageUrls(List<String> imageUrls) {
        if (imageUrls == null || imageUrls.isEmpty()) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>(imageUrls.size());
        for (String url : imageUrls) {
            if (StringUtils.isBlank(url)) {
                throw new BadRequestServiceException("Đường dẫn ảnh không được để trống", ENTITY_NAME, "invalidimageurl");
            }
            String trimmed = url.trim();
            if (trimmed.length() > MAX_IMAGE_URL_LENGTH) {
                throw new BadRequestServiceException("Đường dẫn ảnh vượt quá 512 ký tự", ENTITY_NAME, "imageurltoolong");
            }
            normalized.add(trimmed);
        }
        return normalized;
    }

    private User getCurrentSeller() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository
            .findOneByLogin(login)
            .orElseThrow(() -> new BadRequestServiceException("Tài khoản người bán không tồn tại", ENTITY_NAME, "sellernotfound"));
    }
}
