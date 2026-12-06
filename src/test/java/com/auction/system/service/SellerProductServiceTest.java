package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.dto.ResubmitProductRequestDTO;
import com.auction.system.service.dto.SellerProductDetailDTO;
import com.auction.system.service.dto.SellerProductRequestDTO;
import com.auction.system.service.dto.SellerProductStatusDTO;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Unit tests for {@link SellerProductService}.
 */
@ExtendWith(MockitoExtension.class)
class SellerProductServiceTest {

    private static final String SELLER_LOGIN = "seller_unit";
    private static final Long SELLER_ID = 10L;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private CategoryRepository categoryRepository;

    @Mock
    private ProductImageRepository productImageRepository;

    @Mock
    private ImageAnalysisRepository imageAnalysisRepository;

    @Mock
    private ProductModerationRepository productModerationRepository;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private UserRepository userRepository;

    private AiImageCheckService aiImageCheckService;
    private SellerProductService sellerProductService;

    @BeforeEach
    void setUp() {
        aiImageCheckService = new AiImageCheckService(imageAnalysisRepository);
        sellerProductService = new SellerProductService(
            productRepository,
            categoryRepository,
            productImageRepository,
            imageAnalysisRepository,
            productModerationRepository,
            auctionRepository,
            userRepository,
            aiImageCheckService,
            new AutoAuctionService(auctionRepository),
            mock(PlatformTransactionManager.class)
        );

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(SELLER_LOGIN, "N/A"));
        SecurityContextHolder.setContext(context);

        User seller = new User();
        seller.setId(SELLER_ID);
        seller.setLogin(SELLER_LOGIN);
        lenient().when(userRepository.findOneByLogin(SELLER_LOGIN)).thenReturn(Optional.of(seller));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createProductSavesImagesRunsAiCheckAndReturnsPending() {
        SellerProductRequestDTO req = new SellerProductRequestDTO();
        req.setProductInformation("Đồng hồ Omega Seamaster 300M chính hãng");
        req.setCategoryId(1L);
        req.setCondition("LIKE_NEW");
        req.setImageUrls(List.of("/api/files/img-1.png"));

        when(categoryRepository.existsById(1L)).thenReturn(true);
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product p = invocation.getArgument(0);
            if (p.getId() == null) {
                p.setId(55L);
            }
            return p;
        });
        when(productImageRepository.save(any(ProductImage.class))).thenAnswer(invocation -> {
            ProductImage img = invocation.getArgument(0);
            img.setId(77L);
            return img;
        });
        when(imageAnalysisRepository.save(any(ImageAnalysis.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ImageAnalysis analysis = new ImageAnalysis();
        analysis.setImageId(77L);
        analysis.setIsAiGenerated(false);
        when(imageAnalysisRepository.findByImageIdInOrderByAnalyzedAtDescIdDesc(List.of(77L))).thenReturn(List.of(analysis));

        SellerProductStatusDTO result = sellerProductService.createProduct(req);

        assertThat(result.getProductId()).isEqualTo(55L);
        assertThat(result.getApprovalStatus()).isEqualTo("PENDING");
        verify(imageAnalysisRepository).save(any(ImageAnalysis.class));
    }

    @Test
    void createProductRejectsUntrustedImageUrlsAndTooManyImages() {
        when(categoryRepository.existsById(1L)).thenReturn(true);

        for (String badUrl : List.of(
            "http://169.254.169.254/latest/meta-data",
            "https://evil.example.com/a.jpg",
            "/api/files/../secret.png",
            "/api/files/a.svg"
        )) {
            SellerProductRequestDTO req = new SellerProductRequestDTO();
            req.setProductInformation("Đồng hồ Omega Seamaster 300M chính hãng");
            req.setCategoryId(1L);
            req.setCondition("NEW");
            req.setImageUrls(List.of(badUrl));
            assertThatThrownBy(() -> sellerProductService.createProduct(req))
                .isInstanceOf(BadRequestServiceException.class)
                .hasMessageContaining("Đường dẫn ảnh không hợp lệ");
        }

        SellerProductRequestDTO tooMany = new SellerProductRequestDTO();
        tooMany.setProductInformation("Đồng hồ Omega Seamaster 300M chính hãng");
        tooMany.setCategoryId(1L);
        tooMany.setCondition("NEW");
        tooMany.setImageUrls(
            java.util.stream.IntStream.range(0, 11)
                .mapToObj(i -> "/api/files/img-" + i + ".png")
                .toList()
        );
        assertThatThrownBy(() -> sellerProductService.createProduct(tooMany))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("tối đa 10 ảnh");
        verify(productRepository, never()).save(any(Product.class));
    }

    @Test
    void createProductValidatesInformationCategoryAndCondition() {
        SellerProductRequestDTO shortInfo = new SellerProductRequestDTO();
        shortInfo.setProductInformation("1234");
        shortInfo.setCategoryId(1L);
        shortInfo.setCondition("NEW");

        assertThatThrownBy(() -> sellerProductService.createProduct(shortInfo)).isInstanceOf(BadRequestServiceException.class);

        SellerProductRequestDTO missingCategory = new SellerProductRequestDTO();
        missingCategory.setProductInformation("Đồng hồ chính hãng 2026");
        missingCategory.setCategoryId(999L);
        missingCategory.setCondition("NEW");
        when(categoryRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> sellerProductService.createProduct(missingCategory)).isInstanceOf(BadRequestServiceException.class);

        SellerProductRequestDTO invalidCondition = new SellerProductRequestDTO();
        invalidCondition.setProductInformation("Đồng hồ chính hãng 2026");
        invalidCondition.setCategoryId(1L);
        invalidCondition.setCondition("UNKNOWN");
        when(categoryRepository.existsById(1L)).thenReturn(true);

        assertThatThrownBy(() -> sellerProductService.createProduct(invalidCondition)).isInstanceOf(BadRequestServiceException.class);
    }

    @Test
    void getProductDetailEnforcesOwnershipAndNotFound() {
        when(productRepository.findById(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> sellerProductService.getProductDetail(404L)).isInstanceOf(ResourceNotFoundException.class);

        Product otherSellerProduct = buildProduct(20L, 99L, "PENDING");
        when(productRepository.findById(20L)).thenReturn(Optional.of(otherSellerProduct));
        assertThatThrownBy(() -> sellerProductService.getProductDetail(20L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void getProductDetailComputesFlagsAndLatestModeration() {
        Product product = buildProduct(30L, SELLER_ID, "REJECTED");
        Category category = new Category();
        category.setId(1L);
        category.setCategoryName("Đồng hồ");

        ProductImage img = new ProductImage();
        img.setId(301L);
        img.setProductId(30L);
        img.setImageUrl("/api/files/301.png");

        ImageAnalysis analysis = new ImageAnalysis();
        analysis.setImageId(301L);
        analysis.setIsAiGenerated(false);

        ProductModeration mod = new ProductModeration();
        mod.setProductId(30L);
        mod.setAdminId(1L);
        mod.setDecision("REJECTED");
        mod.setNote("Ảnh mờ");
        mod.setCreatedAt(Instant.parse("2026-11-29T10:00:00Z"));

        when(productRepository.findById(30L)).thenReturn(Optional.of(product));
        when(categoryRepository.findById(1L)).thenReturn(Optional.of(category));
        when(productImageRepository.findByProductIdOrderByIdAsc(30L)).thenReturn(List.of(img));
        when(imageAnalysisRepository.findByImageIdInOrderByAnalyzedAtDescIdDesc(List.of(301L))).thenReturn(List.of(analysis));
        when(productModerationRepository.findTopByProductIdOrderByCreatedAtDescIdDesc(30L)).thenReturn(Optional.of(mod));
        when(auctionRepository.findTopByProductIdOrderByIdDesc(30L)).thenReturn(Optional.empty());

        SellerProductDetailDTO detail = sellerProductService.getProductDetail(30L);

        assertThat(detail.getAiCheckStatus()).isEqualTo(AiImageCheckService.STATUS_PASSED);
        assertThat(detail.isCanEdit()).isTrue();
        assertThat(detail.isCanResubmit()).isTrue();
        assertThat(detail.getLinkedAuctionId()).isNull();
        assertThat(detail.getLatestModeration()).isNotNull();
        assertThat(detail.getLatestModeration().getReason()).isEqualTo("Ảnh mờ");
    }

    @Test
    void updateProductRejectsLinkedAuctionAndNonEditableStatus() {
        Product linked = buildProduct(40L, SELLER_ID, "PENDING");
        when(productRepository.findById(40L)).thenReturn(Optional.of(linked));
        Auction activeAuction = new Auction();
        activeAuction.setId(400L);
        activeAuction.setProductId(40L);
        activeAuction.setStatus("ACTIVE");
        when(auctionRepository.findByProductIdIn(List.of(40L))).thenReturn(List.of(activeAuction));

        SellerProductRequestDTO req = new SellerProductRequestDTO();
        req.setProductInformation("Cập nhật sản phẩm hợp lệ");
        req.setCategoryId(1L);
        req.setCondition("NEW");

        assertThatThrownBy(() -> sellerProductService.updateProduct(40L, req)).isInstanceOf(BadRequestServiceException.class);

        Product approved = buildProduct(41L, SELLER_ID, "APPROVED");
        when(productRepository.findById(41L)).thenReturn(Optional.of(approved));

        assertThatThrownBy(() -> sellerProductService.updateProduct(41L, req)).isInstanceOf(BadRequestServiceException.class);
    }

    @Test
    void deleteProductDeletesImagesAnalysesModerationsAndProduct() {
        Product product = buildProduct(50L, SELLER_ID, "PENDING");
        ProductImage img = new ProductImage();
        img.setId(501L);
        img.setProductId(50L);

        when(productRepository.findById(50L)).thenReturn(Optional.of(product));
        when(productImageRepository.findByProductIdOrderByIdAsc(50L)).thenReturn(List.of(img));

        sellerProductService.deleteProduct(50L);

        verify(imageAnalysisRepository).deleteByImageIdIn(List.of(501L));
        verify(productImageRepository).deleteByProductId(50L);
        verify(productModerationRepository).deleteByProductId(50L);
        verify(productRepository).delete(product);
    }

    @Test
    void resubmitProductAllowedOnlyForRejectedOrWaitingSupplement() {
        Product rejected = buildProduct(60L, SELLER_ID, "REJECTED");
        when(productRepository.findById(60L)).thenReturn(Optional.of(rejected));
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ResubmitProductRequestDTO req = new ResubmitProductRequestDTO();
        req.setNote("Đã cập nhật ảnh");
        SellerProductStatusDTO result = sellerProductService.resubmitProduct(60L, req);

        assertThat(result.getApprovalStatus()).isEqualTo("PENDING");
        verify(productModerationRepository, never()).deleteByProductId(any());

        Product pending = buildProduct(61L, SELLER_ID, "PENDING");
        when(productRepository.findById(61L)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> sellerProductService.resubmitProduct(61L, req)).isInstanceOf(BadRequestServiceException.class);
    }

    private Product buildProduct(Long id, Long sellerId, String approvalStatus) {
        Product product = new Product();
        product.setId(id);
        product.setSellerId(sellerId);
        product.setCategoryId(1L);
        product.setProductInformation("Sản phẩm mẫu để kiểm thử");
        product.setCondition("NEW");
        product.setApprovalStatus(approvalStatus);
        product.setCreatedAt(Instant.now());
        return product;
    }
}
