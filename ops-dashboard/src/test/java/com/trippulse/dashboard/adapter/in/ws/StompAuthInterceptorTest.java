package com.trippulse.dashboard.adapter.in.ws;

import com.trippulse.security.RolesAuthenticationConverter;
import com.trippulse.security.TripPulseClaims;
import com.trippulse.security.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StompAuthInterceptorTest {

    final StompAuthInterceptor interceptor =
            new StompAuthInterceptor(TestJwts.decoder(), new RolesAuthenticationConverter(), Clock.systemUTC());
    final Map<String, Object> session = new HashMap<>();

    Message<byte[]> frame(StompCommand command, String authorization, String destination, Principal user) {
        StompHeaderAccessor stomp = StompHeaderAccessor.create(command);
        stomp.setSessionId("s1");
        stomp.setSessionAttributes(session);
        if (authorization != null) {
            stomp.setNativeHeader("Authorization", authorization);
        }
        if (destination != null) {
            stomp.setDestination(destination);
        }
        stomp.setUser(user);
        stomp.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], stomp.getMessageHeaders());
    }

    Principal connect(String authorization) {
        Message<?> message = interceptor.preSend(frame(StompCommand.CONNECT, authorization, null, null), null);
        return StompHeaderAccessor.wrap(message).getUser();
    }

    @Test
    void anAgentConnectsAndSubscribesToTheFeed() {
        Principal user = connect(TestJwts.agent());

        assertThat(user).isInstanceOfSatisfying(Authentication.class, a -> {
            assertThat(a.getName()).isEqualTo(TestJwts.AGENT_USER);
            assertThat(a.isAuthenticated()).isTrue();
        });
        assertThat(session.get(StompAuthInterceptor.EXPIRES_AT)).isInstanceOf(Instant.class);
        interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/ops", user), null);
    }

    @Test
    void connectWithoutAValidAgentTokenIsRefused() {
        assertThatThrownBy(() -> connect(null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> connect("Basic YWdlbnQ6eA==")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> connect(TestJwts.noRoles())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> connect(TestJwts.bearer(TestJwts.signedByStranger("x", List.of("ADMIN")))))
                .isInstanceOf(AccessDeniedException.class);
        String expired = TestJwts.token(c -> c.issuedAt(Instant.now().minus(Duration.ofHours(2)))
                .expiresAt(Instant.now().minus(Duration.ofHours(1))).claim(TripPulseClaims.ROLES, List.of("AGENT")));
        assertThatThrownBy(() -> connect(TestJwts.bearer(expired))).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void onlyTheOpsTopicCanBeSubscribedAndNothingCanBeSent() {
        Principal user = connect(TestJwts.admin());

        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/other", user), null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SEND, null, "/app/anything", user), null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/ops", null), null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aSessionWhoseTokenHasExpiredCannotSubscribe() {
        Principal user = connect(TestJwts.agent());
        session.put(StompAuthInterceptor.EXPIRES_AT, Instant.now().minusSeconds(1));

        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.SUBSCRIBE, null, "/topic/ops", user), null))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("expired");
    }

    @Test
    void expiredSessionsAreClosedAndOthersLeftAlone() throws Exception {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");
        ExpiringSessions sessions = new ExpiringSessions(Clock.fixed(now, ZoneOffset.UTC));
        WebSocketHandler handler = sessions.decorate(mock(WebSocketHandler.class));
        WebSocketSession expired = socket("a", Map.of(StompAuthInterceptor.EXPIRES_AT, now.minusSeconds(1)));
        WebSocketSession valid = socket("b", Map.of(StompAuthInterceptor.EXPIRES_AT, now.plusSeconds(60)));
        WebSocketSession connecting = socket("c", Map.of());
        handler.afterConnectionEstablished(expired);
        handler.afterConnectionEstablished(valid);
        handler.afterConnectionEstablished(connecting);

        assertThat(sessions.closeExpired()).isEqualTo(1);

        verify(expired).close(ExpiringSessions.TOKEN_EXPIRED);
        verify(valid, never()).close(any(CloseStatus.class));
        verify(connecting, never()).close(any(CloseStatus.class));
        assertThat(sessions.open()).isEqualTo(2);
        handler.afterConnectionClosed(valid, CloseStatus.NORMAL);
        assertThat(sessions.open()).isEqualTo(1);
    }

    static WebSocketSession socket(String id, Map<String, Object> attributes) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getAttributes()).thenReturn(new HashMap<>(attributes));
        return session;
    }
}
