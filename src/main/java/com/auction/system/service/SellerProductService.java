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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Không đặt @Transactional ở mức lớp: {@link #createProduct} và {@link #updateProduct} cố ý chạy ngoài transaction để
 * lời gọi HTTP tới dịch vụ AI không giữ kết nối/transaction DB; các phương thức còn lại khai báo transaction riêng.
 */
@Service
public class SellerProductService {

    private static final String ENTITY_NAME = "product";
    private static final int MIN_INFO_LENGTH = 5;
    private static final int MAX_INFO_LENGTH = 2000;
    private static final int MAX_IMAGE_URL_LENGTH = 512;
    /** Khớp giới hạn MAX_IMAGES = 10 của form tạo/sửa sản phẩm ở FE. */
    static final int MAX_IMAGES_PER_PRODUCT = 10;
    private static final Set<String> EDITABLE_STATUSES = Set.of("DRAFT", "PENDING", "REJECTED", "WAITING_SUPPLEMENT", "AI_CHECKING");
    /** DRAFT: "Lưu nháp sản phẩm" — gửi kiểm duyệt bằng API resubmit. */
    private static final Set<String> RESUBMITTABLE_STATUSES = Set.of("DRAFT", "REJECTED", "WAITING_SUPPLEMENT");
    private static final String STATUS_DRAFT = "DRAFT";

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductImageRepository productImageRepository;
    private final ImageAnalysisRepository imageAnalysisRepository;
    private final ProductModerationRepository productModerationRepository;
    private final AuctionRepository auctionRepository;
    private final UserRepository userRepository;
    private final AiImageCheckService aiImageCheckService;
    private final AutoAuctionService autoAuctionService;
    /** Dùng để ghi DB trong transaction ngắn, tách khỏi các lời gọi HTTP chặn tới dịch vụ AI. */
    private final TransactionTemplate transactionTemplate;

    public SellerProductService(
        ProductRepository productRepository,
        CategoryRepository categoryRepository,
        ProductImageRepository productImageRepository,
        ImageAnalysisRepository imageAnalysisRepository,
        ProductModerationRepository productModerationRepository,
        AuctionRepository auctionRepository,
        UserRepository userRepository,
        AiImageCheckService aiImageCheckService,
        AutoAuctionService autoAuctionService,
        PlatformTransactionManager transactionManager
    ) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
        this.productImageRepository = productImageRepository;
        this.imageAnalysisRepository = imageAnalysisRepository;
        this.productModerationRepository = productModerationRepository;
        this.auctionRepository = auctionRepository;
        this.userRepository = userRepository;
        this.aiImageCheckService = aiImageCheckService;
        this.autoAuctionService = autoAuctionService;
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
                item.setProductName(ProductInfoFormat.parse(product.getProductInformation()).name());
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

    /**
     * Không bọc cả phương thức trong transaction: kiểm tra AI (HTTP chặn) chạy trước, sau đó mới ghi DB trong một
     * transaction ngắn. Nếu AI từ chối ảnh hoặc không khả dụng thì không có gì được lưu (giống hành vi rollback cũ).
     */
    public SellerProductStatusDTO createProduct(SellerProductRequestDTO req) {
        User seller = getCurrentSeller();
        String trimmedInfo = resolveProductInformation(req);
        validateCategoryExists(req.getCategoryId());
        ProductCondition condition = validateCondition(req.getCondition());
        List<String> normalizedUrls = validateImageUrls(req.getImageUrls());
        validateImageCount(0, normalizedUrls.size());
        boolean draft = Boolean.TRUE.equals(req.getSaveAsDraft());
        if (!draft && normalizedUrls.isEmpty()) {
            throw new BadRequestServiceException("Cần ít nhất 1 ảnh thực tế để gửi thẩm định", ENTITY_NAME, "imagerequired");
        }

        // Gọi dịch vụ AI ngoài transaction
        List<AiImageCheckService.AiCheckResult> aiResults = predictImages(normalizedUrls);

        return transactionTemplate.execute(txStatus -> {
            Product product = new Product();
            product.setSellerId(seller.getId());
            product.setCategoryId(req.getCategoryId());
            product.setProductInformation(trimmedInfo);
            product.setCondition(condition.name());
            product.setApprovalStatus("PENDING");
            product.setCreatedAt(Instant.now());
            Product savedProduct = productRepository.save(product);

            List<ProductImage> savedImages = saveNewImagesWithAnalyses(savedProduct.getId(), normalizedUrls, aiResults);
            if (draft) {
                savedProduct.setApprovalStatus(STATUS_DRAFT);
                savedProduct = productRepository.save(savedProduct);
            } else if (!savedImages.isEmpty()) {
                Map<Long, ImageAnalysis> latestAnalyses = loadLatestAnalysisByImageId(savedImages);
                String aiStatus = aiImageCheckService.computeAiCheckStatus(savedImages, latestAnalyses);
                applyApprovalStatusFromAiCheck(savedProduct, aiStatus);
                savedProduct = productRepository.save(savedProduct);
            }
            autoAuctionService.apply(savedProduct.getId(), req.getAutoAuction());

            return new SellerProductStatusDTO(savedProduct.getId(), savedProduct.getApprovalStatus());
        });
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

        Long linkedAuctionId = auctionRepository
            .findTopByProductIdOrderByIdDesc(productId)
            .filter(a -> !AutoAuctionService.isAuto(a.getStatus()))
            .map(Auction::getId)
            .orElse(null);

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
        ProductInfoFormat.Parts parts = ProductInfoFormat.parse(product.getProductInformation());
        dto.setProductName(parts.name());
        dto.setBrand(parts.brand());
        dto.setManufactureYear(parts.manufactureYear());
        dto.setOrigin(parts.origin());
        dto.setDescription(parts.description());
        dto.setAutoAuction(autoAuctionService.describe(productId));
        return dto;
    }

    /**
     * Kiểm tra quyền/trạng thái và gọi AI ngoài transaction; phần ghi DB chạy trong transaction ngắn, khóa dòng sản phẩm
     * (SELECT ... FOR UPDATE) và kiểm tra lại trạng thái để tránh sửa chồng chéo với thao tác đồng thời.
     */
    public SellerProductStatusDTO updateProduct(Long productId, SellerProductRequestDTO req) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());
        assertEditable(product, "Không thể sửa sản phẩm đã gắn phiên đấu giá", "Không thể sửa sản phẩm ở trạng thái ");

        String trimmedInfo = resolveProductInformation(req);
        validateCategoryExists(req.getCategoryId());
        ProductCondition condition = validateCondition(req.getCondition());
        List<String> normalizedUrls = validateImageUrls(req.getImageUrls());
        if (!normalizedUrls.isEmpty()) {
            validateImageCount(productImageRepository.findByProductIdOrderByIdAsc(productId).size(), normalizedUrls.size());
        }

        // Gọi dịch vụ AI ngoài transaction
        List<AiImageCheckService.AiCheckResult> aiResults = predictImages(normalizedUrls);

        return transactionTemplate.execute(txStatus -> {
            Product locked = getOwnedProductForUpdate(productId, seller.getId());
            assertEditable(locked, "Không thể sửa sản phẩm đã gắn phiên đấu giá", "Không thể sửa sản phẩm ở trạng thái ");
            if (!normalizedUrls.isEmpty()) {
                validateImageCount(productImageRepository.findByProductIdOrderByIdAsc(productId).size(), normalizedUrls.size());
            }

            locked.setProductInformation(trimmedInfo);
            locked.setCategoryId(req.getCategoryId());
            locked.setCondition(condition.name());

            saveNewImagesWithAnalyses(locked.getId(), normalizedUrls, aiResults);

            List<ProductImage> allImages = productImageRepository.findByProductIdOrderByIdAsc(locked.getId());
            Map<Long, ImageAnalysis> latestAnalyses = loadLatestAnalysisByImageId(allImages);
            String aiStatus = aiImageCheckService.computeAiCheckStatus(allImages, latestAnalyses);
            if (Boolean.TRUE.equals(req.getSaveAsDraft()) || STATUS_DRAFT.equals(locked.getApprovalStatus())) {
                // Bản nháp chỉ được gửi kiểm duyệt qua API resubmit
                locked.setApprovalStatus(STATUS_DRAFT);
            } else {
                applyApprovalStatusFromAiCheck(locked, aiStatus);
            }

            Product saved = productRepository.save(locked);
            autoAuctionService.apply(saved.getId(), req.getAutoAuction());
            return new SellerProductStatusDTO(saved.getId(), saved.getApprovalStatus());
        });
    }

    private void assertEditable(Product product, String linkedMessage, String statusMessagePrefix) {
        if (hasLinkedAuction(product.getId())) {
            throw new BadRequestServiceException(linkedMessage, ENTITY_NAME, "productlinkedauction");
        }
        if (!EDITABLE_STATUSES.contains(product.getApprovalStatus())) {
            throw new BadRequestServiceException(statusMessagePrefix + product.getApprovalStatus(), ENTITY_NAME, "productnoteditable");
        }
    }

    @Transactional
    public void deleteProductImage(Long productId, Long imageId) {
        User seller = getCurrentSeller();
        Product product = getOwnedProductForUpdate(productId, seller.getId());

        if (hasLinkedAuction(productId)) {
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

    @Transactional
    public void deleteProduct(Long productId) {
        User seller = getCurrentSeller();
        Product product = getOwnedProduct(productId, seller.getId());

        if (hasLinkedAuction(productId)) {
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
        autoAuctionService.deleteForProduct(productId);
        productRepository.delete(product);
    }

    @Transactional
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

        if (STATUS_DRAFT.equals(product.getApprovalStatus()) && productImageRepository.findByProductIdOrderByIdAsc(productId).isEmpty()) {
            throw new BadRequestServiceException("Cần ít nhất 1 ảnh thực tế để gửi thẩm định", ENTITY_NAME, "imagerequired");
        }
        // Bảng product không có cột lưu ghi chú resubmit từ seller; bỏ qua req.getNote() và giữ nguyên lịch sử product_moderation
        product.setApprovalStatus("PENDING");
        Product saved = productRepository.save(product);
        return new SellerProductStatusDTO(saved.getId(), saved.getApprovalStatus());
    }

    /** Gọi AI cho từng ảnh (ngoài transaction); ném lỗi nếu ảnh bị từ chối hoặc dịch vụ AI không khả dụng. */
    private List<AiImageCheckService.AiCheckResult> predictImages(List<String> imageUrls) {
        List<AiImageCheckService.AiCheckResult> results = new ArrayList<>(imageUrls.size());
        for (String url : imageUrls) {
            results.add(aiImageCheckService.predictImageCheck(url));
        }
        return results;
    }

    private List<ProductImage> saveNewImagesWithAnalyses(
        Long productId,
        List<String> imageUrls,
        List<AiImageCheckService.AiCheckResult> aiResults
    ) {
        List<ProductImage> savedImages = new ArrayList<>();
        for (int i = 0; i < imageUrls.size(); i++) {
            ProductImage image = new ProductImage();
            image.setProductId(productId);
            image.setImageUrl(imageUrls.get(i));
            ProductImage savedImage = productImageRepository.save(image);
            aiImageCheckService.saveAnalysis(savedImage.getId(), aiResults.get(i));
            savedImages.add(savedImage);
        }
        return savedImages;
    }

    private void validateImageCount(int existingCount, int newCount) {
        if (existingCount + newCount > MAX_IMAGES_PER_PRODUCT) {
            throw new BadRequestServiceException(
                "Mỗi sản phẩm chỉ được tối đa " + MAX_IMAGES_PER_PRODUCT + " ảnh",
                ENTITY_NAME,
                "toomanyimages"
            );
        }
    }

    private void applyApprovalStatusFromAiCheck(Product product, String aiStatus) {
        if (AiImageCheckService.STATUS_PASSED.equals(aiStatus) || AiImageCheckService.STATUS_NEEDS_REVIEW.equals(aiStatus)) {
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

    /** Như {@link #getOwnedProduct} nhưng khóa dòng sản phẩm (phải gọi trong transaction). */
    private Product getOwnedProductForUpdate(Long productId, Long sellerId) {
        Product product = productRepository
            .findByIdForUpdate(productId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy sản phẩm"));
        if (!product.getSellerId().equals(sellerId)) {
            throw new AccessDeniedException("Bạn không có quyền thao tác trên sản phẩm này");
        }
        return product;
    }

    /** Phiên thật (không tính phiên tự động đang chờ sản phẩm được duyệt). */
    private boolean hasLinkedAuction(Long productId) {
        return auctionRepository
            .findByProductIdIn(List.of(productId))
            .stream()
            .anyMatch(a -> !AutoAuctionService.isAuto(a.getStatus()));
    }

    /** Form mới gửi các trường có cấu trúc → đóng gói vào product_information; form cũ gửi productInformation. */
    private String resolveProductInformation(SellerProductRequestDTO req) {
        if (StringUtils.isBlank(req.getProductName())) {
            return validateProductInformation(req.getProductInformation());
        }
        String name = req.getProductName().trim();
        if (name.length() < 5 || name.length() > 200) {
            throw new BadRequestServiceException("Tên sản phẩm phải từ 5 đến 200 ký tự", ENTITY_NAME, "invalidname");
        }
        String description = StringUtils.trimToEmpty(req.getDescription());
        if (description.length() < 20 || description.length() > 3000) {
            throw new BadRequestServiceException("Mô tả chi tiết phải từ 20 đến 3000 ký tự", ENTITY_NAME, "invaliddescription");
        }
        return ProductInfoFormat.compose(name, req.getBrand(), req.getManufactureYear(), req.getOrigin(), description);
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
                "Tình trạng sản phẩm không hợp lệ. Chỉ chấp nhận NEW, LIKE_NEW, USED hoặc ANTIQUE",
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
            // Chỉ nhận URL do luồng tải ảnh của hệ thống sinh ra (/api/files/... hoặc Cloudinary của hệ thống)
            if (!aiImageCheckService.isTrustedImageUrl(trimmed)) {
                throw new BadRequestServiceException(
                    "Đường dẫn ảnh không hợp lệ. Vui lòng tải ảnh lên qua hệ thống",
                    ENTITY_NAME,
                    "invalidimageurl"
                );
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
