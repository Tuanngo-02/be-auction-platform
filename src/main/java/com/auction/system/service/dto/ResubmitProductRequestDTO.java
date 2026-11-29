package com.auction.system.service.dto;

import jakarta.validation.constraints.Size;
import java.io.Serial;
import java.io.Serializable;

public class ResubmitProductRequestDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Size(max = 500, message = "Ghi chú không được vượt quá 500 ký tự")
    private String note;

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }
}
