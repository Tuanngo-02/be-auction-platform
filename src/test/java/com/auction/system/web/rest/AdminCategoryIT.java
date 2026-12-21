package com.auction.system.web.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.auction.system.IntegrationTest;
import com.auction.system.domain.Category;
import com.auction.system.domain.Product;
import com.auction.system.domain.User;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.service.InterestsCodec;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class AdminCategoryIT {

    private static final String API = "/api/admin/auction/categories";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private UserRepository users;

    private final RequestPostProcessor auctionAdmin = user("admin").roles("AUCTION_ADMIN");

    private static String body(String name) {
        return "{\"categoryName\":" + (name == null ? "null" : "\"" + name + "\"") + "}";
    }

    private Long createCategory(String name) throws Exception {
        String response = mvc
            .perform(post(API).with(auctionAdmin).contentType(MediaType.APPLICATION_JSON).content(body(name)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
        JsonNode data = JSON.readTree(response).path("data");
        return data.path("categoryId").asLong();
    }

    @Test
    void onlyAuctionAdminsCanManageCategories() throws Exception {
        mvc.perform(get(API).with(user("bidder").roles("BIDDER"))).andExpect(status().isForbidden());
        mvc.perform(get(API).with(user("seller").roles("SELLER"))).andExpect(status().isForbidden());
        mvc.perform(get(API).with(user("finance").roles("FINANCE_ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(
            post(API).with(user("support").roles("SUPPORT_ADMIN")).contentType(MediaType.APPLICATION_JSON).content(body("X1"))
        ).andExpect(status().isForbidden());
        mvc.perform(get(API)).andExpect(status().isUnauthorized());

        mvc.perform(get(API).with(auctionAdmin)).andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        mvc.perform(get(API).with(user("sys").roles("SYSTEM_ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void createRenameAndValidateNames() throws Exception {
        Long id = createCategory("  Đồ   gỗ  cổ IT ");
        assertThat(categories.findById(id)).get().extracting(Category::getCategoryName).isEqualTo("Đồ gỗ cổ IT");

        // Trùng tên (không phân biệt hoa thường) → 400
        mvc.perform(post(API).with(auctionAdmin).contentType(MediaType.APPLICATION_JSON).content(body("đồ gỗ CỔ it"))).andExpect(
            status().isBadRequest()
        );
        // Rỗng / quá ngắn → 400
        mvc.perform(post(API).with(auctionAdmin).contentType(MediaType.APPLICATION_JSON).content(body("  "))).andExpect(
            status().isBadRequest()
        );
        mvc.perform(post(API).with(auctionAdmin).contentType(MediaType.APPLICATION_JSON).content(body("A"))).andExpect(
            status().isBadRequest()
        );

        mvc.perform(
            put(API + "/" + id)
                .with(auctionAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("Đồ gỗ IT"))
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.categoryName").value("Đồ gỗ IT"))
            .andExpect(jsonPath("$.data.productCount").value(0));
        assertThat(categories.findById(id)).get().extracting(Category::getCategoryName).isEqualTo("Đồ gỗ IT");

        // Danh sách công khai thấy tên mới
        mvc.perform(get("/api/categories"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.categoryId == " + id + ")].categoryName").value("Đồ gỗ IT"));

        mvc.perform(
            put(API + "/999999")
                .with(auctionAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("Không có IT"))
        ).andExpect(status().isNotFound());
    }

    @Test
    void cannotDeleteCategoryWithProducts() throws Exception {
        Long id = createCategory("Danh mục có hàng IT");
        Product product = new Product();
        product.setSellerId(1L);
        product.setCategoryId(id);
        product.setProductInformation("Tên: Bình gốm IT\nMô tả: bình gốm dùng cho test");
        product.setApprovalStatus("DRAFT");
        product.setCreatedAt(Instant.now());
        products.saveAndFlush(product);

        mvc.perform(get(API).with(auctionAdmin)).andExpect(jsonPath("$.data[?(@.categoryId == " + id + ")].productCount").value(1));
        mvc.perform(delete(API + "/" + id).with(auctionAdmin)).andExpect(status().isBadRequest());
        assertThat(categories.findById(id)).isPresent();
    }

    @Test
    void deleteRemovesCategoryFromUserInterests() throws Exception {
        Long keep = createCategory("Giữ lại IT");
        Long removed = createCategory("Sẽ xóa IT");
        User bidder = users.findOneByLogin("user").orElseThrow();
        bidder.setInterests(InterestsCodec.encodeDone(List.of(keep, removed), "đồ cổ", Instant.now()));
        users.saveAndFlush(bidder);

        mvc.perform(delete(API + "/" + removed).with(auctionAdmin)).andExpect(status().isOk());

        assertThat(categories.findById(removed)).isEmpty();
        User reloaded = users.findById(bidder.getId()).orElseThrow();
        assertThat(InterestsCodec.decode(reloaded.getInterests()).getCategoryIds()).containsExactly(keep);
        assertThat(InterestsCodec.decode(reloaded.getInterests()).getKeywords()).isEqualTo("đồ cổ");

        mvc.perform(delete(API + "/" + removed).with(auctionAdmin)).andExpect(status().isNotFound());
    }
}
