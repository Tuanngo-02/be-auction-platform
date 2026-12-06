package com.auction.system.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.auction.system.domain.Auction;
import com.auction.system.domain.Product;
import com.auction.system.domain.Report;
import com.auction.system.domain.User;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.ReportRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.dto.ReportAuctionRequestDTO;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    @Mock
    private ReportRepository reportRepository;

    @Mock
    private AuctionRepository auctionRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private UserRepository userRepository;

    private ReportService reportService;

    @BeforeEach
    void setUp() {
        reportService = new ReportService(reportRepository, auctionRepository, productRepository, userRepository);
        User user = new User();
        user.setId(4L);
        user.setLogin("bidder@auctionhub.vn");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("bidder@auctionhub.vn", "pw"));
        lenient().when(userRepository.findOneByLogin("bidder@auctionhub.vn")).thenReturn(Optional.of(user));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void reportAuction_shouldCombineReasonAndContentAndReturnSubmitted() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(reportRepository.existsByReporterIdAndAuctionId(4L, 1L)).thenReturn(false);
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> {
            Report r = inv.getArgument(0);
            r.setId(15L);
            return r;
        });

        ReportAuctionRequestDTO req = new ReportAuctionRequestDTO();
        req.setReason("Shill Bidding");
        req.setReportContent("Có dấu hiệu đôn giá bất thường");

        Map<String, Object> res = reportService.reportAuction(1L, req);

        assertThat(res.get("reportId")).isEqualTo(15L);
        assertThat(res.get("status")).isEqualTo("SUBMITTED");
    }

    @Test
    void reportAuction_shouldRejectSellerOwnAuction() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(4L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        ReportAuctionRequestDTO req = new ReportAuctionRequestDTO();
        req.setReportContent("Test");

        assertThatThrownBy(() -> reportService.reportAuction(1L, req))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("Không thể báo cáo");
    }

    @Test
    void reportAuction_shouldRejectDuplicateReport() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(reportRepository.existsByReporterIdAndAuctionId(4L, 1L)).thenReturn(true);

        ReportAuctionRequestDTO req = new ReportAuctionRequestDTO();
        req.setReportContent("Test");

        assertThatThrownBy(() -> reportService.reportAuction(1L, req))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("đã gửi báo cáo");
    }

    @Test
    void reportAuction_shouldTranslateUniqueViolationRaceToAlreadyReported() {
        Auction auction = new Auction();
        auction.setId(1L);
        auction.setProductId(10L);
        Product product = new Product();
        product.setId(10L);
        product.setSellerId(3L);

        when(auctionRepository.findById(1L)).thenReturn(Optional.of(auction));
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(reportRepository.existsByReporterIdAndAuctionId(4L, 1L)).thenReturn(false);
        when(reportRepository.save(any(Report.class))).thenThrow(
            new org.springframework.dao.DataIntegrityViolationException(
                "duplicate key value violates unique constraint \"ux_report_reporter_auction\""
            )
        );

        ReportAuctionRequestDTO req = new ReportAuctionRequestDTO();
        req.setReportContent("Có dấu hiệu đôn giá bất thường");

        assertThatThrownBy(() -> reportService.reportAuction(1L, req))
            .isInstanceOf(BadRequestServiceException.class)
            .hasMessageContaining("đã gửi báo cáo");
    }
}
