package com.auction.system.service;

import com.auction.system.domain.Auction;
import com.auction.system.domain.Report;
import com.auction.system.domain.User;
import com.auction.system.repository.AuctionRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.ReportRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import com.auction.system.service.dto.ReportAuctionRequestDTO;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ReportService {

    private static final String ENTITY_NAME = "report";
    /** Unique constraint tạo bởi changelog 20261207000004_product_support_integrity.xml. */
    static final String UX_REPORT_REPORTER_AUCTION = "ux_report_reporter_auction";

    private final ReportRepository reportRepository;
    private final AuctionRepository auctionRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;

    public ReportService(
        ReportRepository reportRepository,
        AuctionRepository auctionRepository,
        ProductRepository productRepository,
        UserRepository userRepository
    ) {
        this.reportRepository = reportRepository;
        this.auctionRepository = auctionRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
    }

    public Map<String, Object> reportAuction(Long auctionId, ReportAuctionRequestDTO req) {
        User reporter = getCurrentUser();
        Auction auction = auctionRepository
            .findById(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));

        productRepository
            .findById(auction.getProductId())
            .filter(p -> reporter.getId().equals(p.getSellerId()))
            .ifPresent(p -> {
                throw new BadRequestServiceException(
                    "Không thể báo cáo phiên đấu giá từ sản phẩm của bạn",
                    ENTITY_NAME,
                    "sellercannotreport"
                );
            });

        if (reportRepository.existsByReporterIdAndAuctionId(reporter.getId(), auctionId)) {
            throw new BadRequestServiceException("Bạn đã gửi báo cáo cho phiên đấu giá này rồi", ENTITY_NAME, "alreadyreported");
        }

        String content = req.getReportContent().trim();
        String combinedContent = StringUtils.isNotBlank(req.getReason()) ? "[" + req.getReason().trim() + "] " + content : content;

        Report report = new Report();
        report.setReporterId(reporter.getId());
        report.setAuctionId(auctionId);
        report.setReportContent(combinedContent);
        report.setCreatedAt(Instant.now());
        Report saved;
        try {
            // id IDENTITY → INSERT chạy ngay khi save; unique (reporter_id, auction_id) chặn race gửi trùng
            saved = reportRepository.save(report);
        } catch (DataIntegrityViolationException ex) {
            if (ConstraintViolationUtils.isViolationOf(ex, UX_REPORT_REPORTER_AUCTION)) {
                throw new BadRequestServiceException("Bạn đã gửi báo cáo cho phiên đấu giá này rồi", ENTITY_NAME, "alreadyreported");
            }
            throw ex;
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reportId", saved.getId());
        data.put("status", "SUBMITTED");
        return data;
    }

    private User getCurrentUser() {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        return userRepository.findOneByLogin(login).orElseThrow(() -> new AccessDeniedException("Tài khoản không tồn tại"));
    }
}
