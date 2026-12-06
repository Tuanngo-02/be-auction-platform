package com.auction.system.service;

import com.auction.system.service.dto.InterestsDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.lang3.StringUtils;

/**
 * Đọc/ghi cột {@code jhi_user.interests} (VARCHAR 500) dạng JSON gọn:
 *
 * <pre>
 * {"categoryIds":[1,4],"keywords":"đồng hồ cơ cổ","status":"DONE","updatedAt":"2026-12-06T04:35:00Z"}
 * {"status":"SKIPPED","updatedAt":"..."}
 * </pre>
 */
public final class InterestsCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private InterestsCodec() {}

    /** NULL hoặc JSON hỏng → DTO rỗng, status null. */
    public static InterestsDTO decode(String raw) {
        if (StringUtils.isBlank(raw)) {
            return new InterestsDTO();
        }
        try {
            JsonNode node = MAPPER.readTree(raw);
            List<Long> ids = new ArrayList<>();
            for (JsonNode id : node.path("categoryIds")) {
                if (id.canConvertToLong()) {
                    ids.add(id.asLong());
                }
            }
            return new InterestsDTO(ids, StringUtils.trimToNull(node.path("keywords").asText(null)), node.path("status").asText(null));
        } catch (Exception e) {
            return new InterestsDTO();
        }
    }

    public static String encodeDone(List<Long> categoryIds, String keywords, Instant at) {
        ObjectNode node = MAPPER.createObjectNode();
        ArrayNode ids = node.putArray("categoryIds");
        categoryIds.forEach(ids::add);
        if (StringUtils.isNotBlank(keywords)) {
            node.put("keywords", keywords);
        }
        node.put("status", InterestsDTO.STATUS_DONE);
        node.put("updatedAt", at.toString());
        return node.toString();
    }

    public static String encodeSkipped(Instant at) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("status", InterestsDTO.STATUS_SKIPPED);
        node.put("updatedAt", at.toString());
        return node.toString();
    }
}
