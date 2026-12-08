package com.trippulse.dashboard.adapter.in.ws;

import com.trippulse.dashboard.adapter.out.ws.StompOpsPublisher;
import com.trippulse.security.Roles;
import com.trippulse.security.RolesAuthenticationConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Authentication for the live feed, at the STOMP level. Browsers cannot put an Authorization header
 * on a WebSocket handshake, so the HTTP upgrade is open and the token travels in the CONNECT frame
 * instead; nothing flows until it has been checked.
 * <ul>
 *   <li>CONNECT needs a valid token with the AGENT role (admins have it too). The token's expiry is
 *       kept with the session, and {@link ExpiringSessions} closes the socket when it passes.</li>
 *   <li>SUBSCRIBE is allowed to {@code /topic/ops} only, by an authenticated, unexpired session.</li>
 *   <li>SEND is refused: the feed is one-way, and actions go through the HTTP API, where they are
 *       authorised and audited.</li>
 * </ul>
 * A refusal throws, which makes Spring answer with a STOMP ERROR frame and close the connection.
 */
public final class StompAuthInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompAuthInterceptor.class);
    static final String EXPIRES_AT = "trippulse.tokenExpiresAt";

    private final JwtDecoder decoder;
    private final RolesAuthenticationConverter converter;
    private final Clock clock;

    public StompAuthInterceptor(JwtDecoder decoder, RolesAuthenticationConverter converter, Clock clock) {
        this.decoder = decoder;
        this.converter = converter;
        this.clock = clock;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor stomp = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (stomp == null || stomp.getCommand() == null) {
            return message;   // heart-beats
        }
        switch (stomp.getCommand()) {
            case CONNECT, STOMP -> connect(stomp);
            case SUBSCRIBE -> subscribe(stomp);
            case SEND -> throw new AccessDeniedException("this feed is read-only");
            default -> {
                // UNSUBSCRIBE, DISCONNECT, ACK, NACK: nothing to check
            }
        }
        return message;
    }

    private void connect(StompHeaderAccessor stomp) {
        String header = stomp.getFirstNativeHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new AccessDeniedException("a bearer token is required");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(header.substring(7).strip());
        } catch (JwtException e) {
            log.debug("STOMP CONNECT with an invalid token: {}", e.getMessage());
            throw new AccessDeniedException("invalid token");
        }
        AbstractAuthenticationToken auth = converter.convert(jwt);
        if (auth.getAuthorities().stream().noneMatch(a -> ("ROLE_" + Roles.AGENT).equals(a.getAuthority()))) {
            throw new AccessDeniedException("the AGENT role is required");
        }
        stomp.setUser(auth);   // Spring keeps it for the rest of the session
        Map<String, Object> session = stomp.getSessionAttributes();
        if (session != null) {
            session.put(EXPIRES_AT, jwt.getExpiresAt());
        }
        log.debug("STOMP session {} for '{}'", stomp.getSessionId(), auth.getName());
    }

    private void subscribe(StompHeaderAccessor stomp) {
        if (!(stomp.getUser() instanceof Authentication auth) || !auth.isAuthenticated()) {
            throw new AccessDeniedException("not connected");
        }
        if (expired(stomp.getSessionAttributes(), clock.instant())) {
            throw new AccessDeniedException("token expired");
        }
        if (!StompOpsPublisher.TOPIC.equals(stomp.getDestination())) {
            throw new AccessDeniedException("unknown destination");
        }
    }

    static boolean expired(Map<String, Object> session, Instant now) {
        return session == null || !(session.get(EXPIRES_AT) instanceof Instant expiresAt) || !now.isBefore(expiresAt);
    }
}
