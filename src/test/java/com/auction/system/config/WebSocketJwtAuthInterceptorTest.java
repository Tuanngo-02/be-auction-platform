package com.auction.system.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.auction.system.security.AuthoritiesConstants;
import com.auction.system.security.SecurityUtils;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class WebSocketJwtAuthInterceptorTest {

    private JwtDecoder jwtDecoder;
    private WebSocketJwtAuthInterceptor interceptor;
    private MessageChannel channel;

    @BeforeEach
    void setUp() {
        jwtDecoder = mock(JwtDecoder.class);
        interceptor = new WebSocketJwtAuthInterceptor(jwtDecoder);
        channel = mock(MessageChannel.class);
    }

    @Test
    void connectWithValidBearerToken_setsAuthenticatedUser() {
        Jwt jwt = new Jwt(
            "valid-token",
            Instant.now(),
            Instant.now().plusSeconds(60),
            Map.of("alg", "HS512"),
            Map.of("sub", "bidder@auctionhub.vn", SecurityUtils.AUTHORITIES_CLAIM, AuthoritiesConstants.BIDDER)
        );
        when(jwtDecoder.decode("valid-token")).thenReturn(jwt);

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer valid-token");
        accessor.setLeaveMutable(true);
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        interceptor.preSend(msg, channel);

        assertThat(accessor.getUser()).isInstanceOf(JwtAuthenticationToken.class);
        JwtAuthenticationToken auth = (JwtAuthenticationToken) accessor.getUser();
        assertThat(auth.getName()).isEqualTo("bidder@auctionhub.vn");
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly(AuthoritiesConstants.BIDDER);
    }

    @Test
    void connectWithInvalidToken_throwsMessageDeliveryException() {
        when(jwtDecoder.decode("bad-token")).thenThrow(new JwtException("Invalid token"));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer bad-token");
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(msg, channel)).isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void sendWithoutAuth_throwsMessageDeliveryException() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/app/auction/1/bid");
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(msg, channel)).isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void sendToBrokerDestination_isRejectedEvenWhenAuthenticated() {
        for (String dest : List.of("/topic/auction/1", "/queue/errors", "/user/bidder/queue/notifications")) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
            accessor.setDestination(dest);
            accessor.setUser(new UsernamePasswordAuthenticationToken("bidder", null, List.of()));
            Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThatThrownBy(() -> interceptor.preSend(msg, channel)).isInstanceOf(MessageDeliveryException.class);
        }
    }

    @Test
    void sendToAppDestination_isAllowedWhenAuthenticated() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination("/app/auction/1/bid");
        accessor.setUser(new UsernamePasswordAuthenticationToken("bidder", null, List.of()));
        Message<byte[]> msg = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThat(interceptor.preSend(msg, channel)).isSameAs(msg);
    }

    @Test
    void subscribeAdminTopic_requiresAuctionAdminOrSuperAdmin() {
        StompHeaderAccessor bidderSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        bidderSub.setDestination("/topic/admin/fraud-alerts");
        bidderSub.setUser(
            new UsernamePasswordAuthenticationToken("bidder", null, List.of(new SimpleGrantedAuthority(AuthoritiesConstants.BIDDER)))
        );
        Message<byte[]> bidderMsg = MessageBuilder.createMessage(new byte[0], bidderSub.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(bidderMsg, channel)).isInstanceOf(MessageDeliveryException.class);

        StompHeaderAccessor adminSub = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        adminSub.setDestination("/topic/admin/fraud-alerts");
        adminSub.setUser(
            new UsernamePasswordAuthenticationToken("admin", null, List.of(new SimpleGrantedAuthority(AuthoritiesConstants.AUCTION_ADMIN)))
        );
        Message<byte[]> adminMsg = MessageBuilder.createMessage(new byte[0], adminSub.getMessageHeaders());

        assertThat(interceptor.preSend(adminMsg, channel)).isSameAs(adminMsg);
    }
}
