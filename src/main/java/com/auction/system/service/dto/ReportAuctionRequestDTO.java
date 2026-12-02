package com.auction.system.service.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class ReportAuctionRequestDTO {

    @Size(max = 150, message = "Lý do báo cáo tối đa 150 ký tự")
    private String reason;

    @NotBlank(message = "Nội dung báo cáo không được để trống")
    @Size(max = 2000, message = "Nội dung báo cáo tối đa 2000 ký tự")
    private String reportContent;

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getReportContent() {
        return reportContent;
    }

    public void setReportContent(String reportContent) {
        this.reportContent = reportContent;
    }
}
