package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.Authority;
import com.auction.system.domain.User;
import com.auction.system.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Integration tests for Super Admin account management ({@code /api/admin/accounts}). */
@AutoConfigureMockMvc
@IntegrationTest
@Transactional
@WithMockUser(username = "admin", authorities = "ROLE_SUPER_ADMIN")
class AdminAccountIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode create(String fullName, String email, String phone, String role) throws Exception {
        String body = mapper
            .createObjectNode()
            .put("fullName", fullName)
            .put("email", email)
            .put("phone", phone)
            .put("role", role)
            .put("sendEmail", false)
            .toString();
        String res = mockMvc
            .perform(post("/api/admin/accounts").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
        return mapper.readTree(res).get("data");
    }

    @Test
    void superAdminCreatesAccountForEveryAssignableRole() throws Exception {
        String[] roles = {
            "ROLE_SYSTEM_ADMIN",
            "ROLE_AUCTION_ADMIN",
            "ROLE_FINANCE_ADMIN",
            "ROLE_SUPPORT_ADMIN",
            "ROLE_SELLER",
            "ROLE_BIDDER",
        };
        for (String role : roles) {
            String email = "acc_it_" + role.toLowerCase() + "@example.com";
            JsonNode data = create("Tài khoản " + role, email, null, role);
            assertThat(data.at("/account/status").asText()).isEqualTo("PENDING");
            assertThat(data.at("/activationLink").asText()).startsWith("http://localhost:3000/admin/activate?token=act_");
            assertThat(data.at("/emailSent").asBoolean()).isFalse();

            User saved = userRepository.findOneWithAuthoritiesByLogin(email).orElseThrow();
            assertThat(saved.isActivated()).isFalse();
            assertThat(saved.getAuthorities().stream().map(Authority::getName)).contains(role);
            assertThat(saved.getCreatedBy()).isEqualTo("admin");
        }
        // Người bán được tạo kèm role người mua, giống luồng đăng ký.
        User seller = userRepository.findOneWithAuthoritiesByLogin("acc_it_role_seller@example.com").orElseThrow();
        assertThat(seller.getAuthorities().stream().map(Authority::getName)).containsExactlyInAnyOrder("ROLE_SELLER", "ROLE_BIDDER");

        mockMvc
            .perform(get("/api/admin/accounts").param("keyword", "acc_it_").param("size", "50"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(6));
        mockMvc
            .perform(get("/api/admin/accounts").param("keyword", "acc_it_").param("role", "FINANCE_ADMIN"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.items[0].email").value("acc_it_role_finance_admin@example.com"));
        mockMvc
            .perform(get("/api/admin/accounts/meta"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.assignableRoles", containsInAnyOrder(roles)));
    }

    @Test
    void rejectsInvalidOrDuplicateInput() throws Exception {
        create("Người Mua", "acc_it_dup@example.com", "0911222333", "BIDDER");
        String[][] cases = {
            { "Người Khác", "acc_it_dup@example.com", "0911222444", "BIDDER", "error.emailexists" },
            { "Người Khác", "acc_it_x1@example.com", "0911222333", "BIDDER", "error.phoneexists" },
            { "Người Khác", "acc_it_x2@example.com", "", "ROLE_SUPER_ADMIN", "error.invalidrole" },
            { "Người Khác", "acc_it_x3@example.com", "", "ROLE_UNKNOWN", "error.invalidrole" },
            { "Người Khác", "not-an-email", "", "BIDDER", "error.invalidemail" },
            { "A", "acc_it_x4@example.com", "", "BIDDER", "error.invalidfullname" },
            { "Người Khác", "acc_it_x5@example.com", "12345", "BIDDER", "error.invalidphone" },
        };
        for (String[] c : cases) {
            String body = mapper
                .createObjectNode()
                .put("fullName", c[0])
                .put("email", c[1])
                .put("phone", c[2])
                .put("role", c[3])
                .put("sendEmail", false)
                .toString();
            mockMvc
                .perform(post("/api/admin/accounts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(c[4]));
        }
    }

    @Test
    void activationLinkLetsUserSetPasswordThenAccountCanBeLocked() throws Exception {
        JsonNode data = create("Quản Trị Đấu Giá", "acc_it_activate@example.com", null, "ROLE_AUCTION_ADMIN");
        long id = data.at("/account/id").asLong();
        String link = data.at("/activationLink").asText();
        String token = link.substring(link.indexOf("token=") + 6);

        // Cấp lại liên kết khi chưa kích hoạt.
        mockMvc
            .perform(
                post("/api/admin/accounts/" + id + "/activation-link")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"sendEmail\":false}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.activationLink", startsWith("http://localhost:3000/admin/activate?token=act_")));

        mockMvc.perform(get("/api/admin/auth/activation").param("token", token)).andExpect(status().isOk());
        mockMvc
            .perform(
                post("/api/admin/auth/activate")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"activationToken\":\"" + token + "\",\"newPassword\":\"matkhau123\",\"confirmPassword\":\"matkhau123\"}")
            )
            .andExpect(status().isOk());
        assertThat(userRepository.findById(id).orElseThrow().isActivated()).isTrue();

        mockMvc
            .perform(post("/api/admin/accounts/" + id + "/activation-link"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.alreadyactivated"));

        mockMvc
            .perform(
                patch("/api/admin/accounts/" + id + "/status")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"LOCKED\"}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("LOCKED"));
        mockMvc
            .perform(get("/api/admin/accounts").param("keyword", "acc_it_activate").param("status", "LOCKED"))
            .andExpect(jsonPath("$.data.items[*].id", hasItem((int) id)));
        mockMvc
            .perform(
                patch("/api/admin/accounts/" + id + "/status")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"ACTIVE\"}")
            )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ACTIVE"));
    }

    @Test
    void cannotLockSelfOrSuperAdminAndUnknownAccountIs404() throws Exception {
        User admin = userRepository.findOneByLogin("admin").orElseThrow();
        mockMvc
            .perform(
                patch("/api/admin/accounts/" + admin.getId() + "/status")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"LOCKED\"}")
            )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("error.selfupdate"));
        mockMvc
            .perform(
                patch("/api/admin/accounts/987654321/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"LOCKED\"}")
            )
            .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(username = "system_admin_it", authorities = "ROLE_SYSTEM_ADMIN")
    void onlySuperAdminCanManageAccounts() throws Exception {
        mockMvc.perform(get("/api/admin/accounts")).andExpect(status().isForbidden());
        mockMvc
            .perform(post("/api/admin/accounts").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@example.com\"}"))
            .andExpect(status().isForbidden());
    }
}
