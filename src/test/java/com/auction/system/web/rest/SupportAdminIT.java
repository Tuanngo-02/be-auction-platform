package com.auction.system.web.rest;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.Authority;
import com.auction.system.domain.Complaint;
import com.auction.system.domain.User;
import com.auction.system.repository.AuthorityRepository;
import com.auction.system.repository.ComplaintRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.AuthoritiesConstants;
import java.time.Instant;
import java.util.Set;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Integration tests for Support Admin complaint handling (TASK-009). */
@AutoConfigureMockMvc
@IntegrationTest
class SupportAdminIT {

    private static final String SUPPORT_LOGIN = "support_admin_it";
    private static final String OTHER_SUPPORT_LOGIN = "support_admin_2_it";
    private static final String REQUESTER_LOGIN = "requester_support_it";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthorityRepository authorityRepository;

    @Autowired
    private ComplaintRepository complaintRepository;

    private User requester;
    private Complaint complaint;

    @BeforeEach
    void initData() {
        createUser(SUPPORT_LOGIN, true);
        createUser(OTHER_SUPPORT_LOGIN, true);
        requester = createUser(REQUESTER_LOGIN, false);
        complaint = new Complaint();
        complaint.setRequesterId(requester.getId());
        complaint.setComplaintContent("Khiếu nại kiểm thử cho bộ phận hỗ trợ");
        complaint.setCreatedAt(Instant.now());
        complaint = complaintRepository.saveAndFlush(complaint);
    }

    private User createUser(String login, boolean support) {
        User user = new User();
        user.setLogin(login);
        user.setEmail(login + "@example.com");
        user.setPassword(RandomStringUtils.insecure().nextAlphanumeric(60));
        user.setActivated(true);
        user.setFullName(login);
        user.setLangKey("vi");
        if (support) {
            Authority authority = authorityRepository.findById(AuthoritiesConstants.SUPPORT_ADMIN).orElseThrow();
            user.setAuthorities(Set.of(authority));
        }
        return userRepository.saveAndFlush(user);
    }

    private String message(String content) {
        return "{\"recipientIds\":[" + requester.getId() + "],\"content\":\"" + content + "\"}";
    }

    @Test
    @Transactional
    @WithMockUser(username = SUPPORT_LOGIN, authorities = "ROLE_SUPPORT_ADMIN")
    void fullComplaintLifecycle() throws Exception {
        mockMvc
            .perform(get("/api/admin/support/complaints").param("status", "PENDING").param("size", "100"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[*].complaintId", hasItem(complaint.getId().intValue())));

        mockMvc
            .perform(patch("/api/admin/support/complaints/{id}/assign", complaint.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));

        mockMvc
            .perform(
                post("/api/admin/support/complaints/{id}/evidence-requests", complaint.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(message("Vui lòng gửi ảnh chụp sản phẩm khi nhận"))
            )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.complaintStatus").value("WAITING_EVIDENCE"));

        mockMvc
            .perform(get("/api/admin/support/complaints/{id}", complaint.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("WAITING_EVIDENCE"))
            .andExpect(jsonPath("$.data.evidenceRequests.length()").value(2 - 1));

        mockMvc
            .perform(
                post("/api/admin/support/complaints/{id}/responses", complaint.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(message("Đã nhận được bằng chứng, đang xác minh với người bán"))
            )
            .andExpect(status().isCreated());

        mockMvc
            .perform(
                patch("/api/admin/support/complaints/{id}/process", complaint.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"RESOLVED\",\"resolutionNote\":\"Đã xác minh, đề nghị hoàn tiền 100%\"}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("RESOLVED"));

        mockMvc
            .perform(
                patch("/api/admin/support/complaints/{id}/process", complaint.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"RESOLVED\",\"resolutionNote\":\"Giải quyết lần thứ hai\"}")
            )
            .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    @WithMockUser(username = OTHER_SUPPORT_LOGIN, authorities = "ROLE_SUPPORT_ADMIN")
    void duplicateAssignmentIsRejectedAndNonPartyRecipientRejected() throws Exception {
        User first = userRepository.findOneByLogin(SUPPORT_LOGIN).orElseThrow();
        complaint.setSupportAdminId(first.getId());
        complaintRepository.saveAndFlush(complaint);

        mockMvc.perform(patch("/api/admin/support/complaints/{id}/assign", complaint.getId())).andExpect(status().isBadRequest());
        mockMvc
            .perform(
                post("/api/admin/support/complaints/{id}/responses", complaint.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(message("Phản hồi từ người không phụ trách"))
            )
            .andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    @WithMockUser(username = SUPPORT_LOGIN, authorities = "ROLE_SUPPORT_ADMIN")
    void invalidRecipientIsRejected() throws Exception {
        mockMvc.perform(patch("/api/admin/support/complaints/{id}/assign", complaint.getId())).andExpect(status().isOk());
        mockMvc
            .perform(
                post("/api/admin/support/complaints/{id}/responses", complaint.getId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"recipientIds\":[999999],\"content\":\"Nội dung phản hồi hợp lệ\"}")
            )
            .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/admin/support/overview")).andExpect(status().isOk());
    }

    @Test
    @Transactional
    @WithMockUser(username = REQUESTER_LOGIN, authorities = "ROLE_BIDDER")
    void bidderIsForbidden() throws Exception {
        mockMvc.perform(get("/api/admin/support/complaints")).andExpect(status().isForbidden());
    }
}
