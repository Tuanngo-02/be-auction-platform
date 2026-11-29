package com.auction.system.service.dto;

import java.io.Serial;
import java.io.Serializable;

public class FileUploadResponseDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String fileUrl;
    private String fileName;
    private long size;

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
}
