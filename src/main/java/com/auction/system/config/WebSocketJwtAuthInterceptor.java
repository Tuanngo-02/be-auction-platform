package com.auction.system.config;

import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import java.util.*;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class WebSocketJwtAuthInterceptor implements ChannelInterceptor {

    /** Tiền tố đích ứng dụng, khớp {@code setApplicationDestinationPrefixes("/app")} trong WebSocketConfig. */
    static final String APP_DESTINATION_PREFIX = "/app/";

    private static final Set<String> ADMIN_ALERT_ROLES = Set.of(
        AuthoritiesConstants.SUPER_ADMIN,
        AuthoritiesConstants.SYSTEM_ADMIN,
        AuthoritiesConstants.AUCTION_ADMIN
    );

    private final JwtDecoder jwtDecoder;

    public WebSocketJwtAuthInterceptor(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String token = resolveToken(accessor);
            if (token != null) {
                try {
                    Jwt jwt = jwtDecoder.decode(token);
                    Collection<GrantedAuthority> authorities = extractAuthorities(jwt);
                    Authentication auth = new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
                    accessor.setUser(auth);
                } catch (JwtException ex) {
                    throw new MessageDeliveryException(message, "Invalid or expired JWT token", ex);
                }
            }
            return message;
        }

        String destination = accessor.getDestination();
        if (StompCommand.SEND.equals(accessor.getCommand())) {
            if (accessor.getUser() == null) {
                throw new MessageDeliveryException(message, "Authentication required to send STOMP messages");
            }
            // Chỉ cho client SEND tới controller (/app/**). Chặn gửi thẳng vào broker (/topic, /queue, /user)
            // để giả mạo sự kiện NEW_BID / AUCTION_ENDED cho người khác.
            if (destination == null || !destination.startsWith(APP_DESTINATION_PREFIX)) {
                throw new MessageDeliveryException(message, "Forbidden: SEND only allowed to application destinations");
            }
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand()) && destination != null) {
            if (destination.startsWith("/user/") && accessor.getUser() == null) {
                throw new MessageDeliveryException(message, "Authentication required to subscribe to user queue");
            }
            if (destination.startsWith("/topic/admin/")) {
                if (!(accessor.getUser() instanceof Authentication auth) || !hasAdminAlertAccess(auth)) {
                    throw new MessageDeliveryException(message, "Forbidden: Auction Admin role required");
                }
            }
        }

        return message;
    }

    private String resolveToken(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            if (!token.isEmpty()) {
                return token;
            }
        }
        String tokenHeader = accessor.getFirstNativeHeader("token");
        if (tokenHeader != null && !tokenHeader.isBlank()) {
            return tokenHeader.trim();
        }
        return null;
    }

    private Collection<GrantedAuthority> extractAuthorities(Jwt jwt) {
        Object claim = jwt.getClaim(SecurityUtils.AUTHORITIES_CLAIM);
        if (claim instanceof String str) {
            return Arrays.stream(str.trim().split("\\s+"))
                .filter(s -> !s.isBlank())
                .map(s -> (GrantedAuthority) new SimpleGrantedAuthority(s))
                .toList();
        }
        if (claim instanceof Collection<?> col) {
            return col
                .stream()
                .map(Object::toString)
                .filter(s -> !s.isBlank())
                .map(s -> (GrantedAuthority) new SimpleGrantedAuthority(s))
                .toList();
        }
        return List.of();
    }

    private boolean hasAdminAlertAccess(Authentication auth) {
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(ADMIN_ALERT_ROLES::contains);
    }
}
