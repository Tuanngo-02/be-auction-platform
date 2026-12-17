package com.auction.system.web.rest;

import com.auction.system.security.SecurityUtils;
import com.auction.system.service.ChatbotClient;
import com.auction.system.service.dto.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Trợ lý hỏi đáp AuctionHub (điều khoản, hướng dẫn sử dụng, pháp luật chung).
 * Công khai cho cả khách: khóa rate limit gửi sang chatbot là {@code user:<id>} khi đã đăng nhập, ngược lại {@code guest:<ip>}.
 */
@RestController
@RequestMapping("/api/chatbot")
public class ChatbotController {

    /** Body của POST /api/chatbot/chat. */
    public record ChatRequest(@NotBlank @Size(max = 2000) String message, @Size(max = 128) String sessionId) {}

    private final ChatbotClient chatbotClient;

    public ChatbotController(ChatbotClient chatbotClient) {
        this.chatbotClient = chatbotClient;
    }

    /**
     * POST /api/chatbot/chat {message, sessionId} → {status, route, answer, citations[], legal_references[], verified, disclaimer, ...}.
     * status: GROUNDED | GENERAL_KNOWLEDGE | ABSTAINED | BLOCKED | OUT_OF_SCOPE | RATE_LIMITED | FALLBACK.
     */
    @PostMapping("/chat")
    public ResponseEntity<ApiResponse<Map<String, Object>>> chat(@Valid @RequestBody ChatRequest body, HttpServletRequest request) {
        String clientKey = SecurityUtils.getCurrentUserId()
            .map(id -> "user:" + id)
            .orElseGet(() -> "guest:" + request.getRemoteAddr());
        Map<String, Object> answer = chatbotClient.ask(body.message().trim(), body.sessionId(), clientKey);
        return ResponseEntity.ok(ApiResponse.success(answer));
    }

    /** GET /api/chatbot/status → {ready: true|false}; FE dùng để biết trợ lý có sẵn sàng không. */
    @GetMapping("/status")
    public ResponseEntity<ApiResponse<Map<String, Boolean>>> status() {
        return ResponseEntity.ok(ApiResponse.success(Map.of("ready", chatbotClient.isReady())));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleInvalid(MethodArgumentNotValidException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(HttpStatus.BAD_REQUEST.value(), "Câu hỏi trống hoặc dài quá 2000 ký tự"));
    }
}
