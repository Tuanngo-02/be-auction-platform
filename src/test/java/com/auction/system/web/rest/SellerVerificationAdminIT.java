package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.Authority;
import com.auction.system.domain.User;
import com.auction.system.repository.AuthorityRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.AuthoritiesConstants;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.HashSet;
import java.util.Set;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class SellerVerificationAdminIT {

    private static final String SUBMIT = "/api/users/me/seller-verification";
    private static final String REVIEW = "/api/admin/accounts/seller-verifications";
    private static final String LOGIN = "seller-verification-it";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private AuthorityRepository authorities;

    @Autowired
    private PasswordEncoder passwords;

    @Test
    void restrictsDocumentsAndReviewsResubmissionBeforeGrantingSellerRole() throws Exception {
        User bidder = new User();
        bidder.setLogin(LOGIN);
        bidder.setEmail(LOGIN + "@example.com");
        bidder.setPassword(passwords.encode("Password123!"));
        bidder.setActivated(true);
        bidder.setAuthorities(new HashSet<>(Set.of(authorities.findById(AuthoritiesConstants.BIDDER).orElseThrow())));
        Long id = users.saveAndFlush(bidder).getId();
        String detail = REVIEW + "/" + id;

        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", buffer);
        byte[] image = buffer.toByteArray();
        var front = new MockMultipartFile("front", "front.png", "image/png", image);
        var back = new MockMultipartFile("back", "back.png", "image/png", image);
        var buyer = user(LOGIN).roles("BIDDER");
        var admin = user("admin").roles("SUPER_ADMIN");

        mvc.perform(multipart(SUBMIT).file(front).file(back).param("idCardNumber", "012345678901").with(buyer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        mvc.perform(multipart(SUBMIT).file(front).file(back).param("idCardNumber", "012345678901").with(buyer))
            .andExpect(status().isBadRequest());
        mvc.perform(get(detail + "/images/front").param("revision", "1").with(buyer)).andExpect(status().isForbidden());
        mvc.perform(get(detail).with(user("admin").roles("SYSTEM_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get(REVIEW).with(admin)).andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isArray());
        mvc.perform(get(detail).with(admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.privateImages").value(true)).andExpect(jsonPath("$.data.revision").value(1));
        mvc.perform(get(detail + "/images/front").param("revision", "1").with(admin)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(image));

        mvc.perform(patch(detail).with(admin).contentType(MediaType.APPLICATION_JSON).content("""
            {"status":"REJECTED","revision":1,"reason":""}
            """)).andExpect(status().isBadRequest());
        mvc.perform(patch(detail).with(admin).contentType(MediaType.APPLICATION_JSON).content("""
            {"status":"REJECTED","revision":1,"reason":"Ảnh cần rõ nét hơn"}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(bidder.getSellerVerificationReason()).isEqualTo("Ảnh cần rõ nét hơn");
        assertThat(bidder.getAuthorities()).extracting(Authority::getName).containsExactly(AuthoritiesConstants.BIDDER);

        mvc.perform(multipart(SUBMIT).file(front).file(back).param("idCardNumber", "012345678902").with(buyer))
            .andExpect(status().isOk());
        // The enclosing test transaction defers the JPA flush that normally happens when the request commits.
        users.flush();
        mvc.perform(get(detail + "/images/front").param("revision", "1").with(admin)).andExpect(status().isNotFound());
        mvc.perform(get(detail + "/images/front").param("revision", "2").with(admin)).andExpect(status().isOk());
        mvc.perform(patch(detail).with(admin).contentType(MediaType.APPLICATION_JSON).content("""
            {"status":"VERIFIED","revision":1}
            """)).andExpect(status().isBadRequest());
        mvc.perform(patch(detail).with(admin).contentType(MediaType.APPLICATION_JSON).content("""
            {"status":"VERIFIED","revision":2}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("VERIFIED"));
        assertThat(bidder.getSellerVerificationReason()).isNull();
        assertThat(bidder.getAuthorities()).extracting(Authority::getName)
            .containsExactlyInAnyOrder(AuthoritiesConstants.BIDDER, AuthoritiesConstants.SELLER);
        mvc.perform(get("/api/me/notifications").with(buyer)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(2));
        mvc.perform(multipart(SUBMIT).file(front).file(back).param("idCardNumber", "012345678903").with(buyer))
            .andExpect(status().isBadRequest());
    }
}
