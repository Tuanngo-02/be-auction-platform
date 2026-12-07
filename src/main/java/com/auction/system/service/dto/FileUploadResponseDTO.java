package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class FileUploadResponseDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String fileUrl;
    private String fileName;
    private long size;
    private Boolean aiGenerated;
    private Double aiProbability;
    private String aiLabel;
    private Boolean needsReview;

    public FileUploadResponseDTO() {}

    public FileUploadResponseDTO(String fileUrl, String fileName, long size) {
        this.fileUrl = fileUrl;
        this.fileName = fileName;
        this.size = size;
    }

    public String getFileUrl() {
        return fileUrl;
    }

    public void setFileUrl(String fileUrl) {
        this.fileUrl = fileUrl;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    public Boolean getAiGenerated() {
        return aiGenerated;
    }

    public void setAiGenerated(Boolean aiGenerated) {
        this.aiGenerated = aiGenerated;
    }

    public Double getAiProbability() {
        return aiProbability;
    }

    public void setAiProbability(Double aiProbability) {
        this.aiProbability = aiProbability;
    }

    public String getAiLabel() {
        return aiLabel;
    }

    public void setAiLabel(String aiLabel) {
        this.aiLabel = aiLabel;
    }

    public Boolean getNeedsReview() {
        return needsReview;
    }

    public void setNeedsReview(Boolean needsReview) {
        this.needsReview = needsReview;
    }
}
