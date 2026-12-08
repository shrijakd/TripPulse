package com.trippulse.dashboard.adapter.in.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps track of open sockets and closes those whose token has expired, so a session lasts no longer
 * than the token that opened it. The browser then reconnects with a fresh token, or signs in again.
 * Sessions that have not completed CONNECT yet are left to the transport's time-to-first-message.
 */
public final class ExpiringSessions implements WebSocketHandlerDecoratorFactory {

    private static final Logger log = LoggerFactory.getLogger(ExpiringSessions.class);
    static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4401, "token expired");

    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Clock clock;

    public ExpiringSessions(Clock clock) {
        this.clock = clock;
    }

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessions.put(session.getId(), session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                sessions.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    /** Called periodically. Returns how many sessions it closed. */
    public int closeExpired() {
        Instant now = clock.instant();
        int closed = 0;
        for (WebSocketSession session : sessions.values()) {
            Map<String, Object> attributes = session.getAttributes();
            if (attributes.containsKey(StompAuthInterceptor.EXPIRES_AT) && StompAuthInterceptor.expired(attributes, now)) {
                try {
                    session.close(TOKEN_EXPIRED);
                    closed++;
                } catch (IOException e) {
                    log.debug("Closing session {}: {}", session.getId(), e.toString());
                }
                sessions.remove(session.getId());
            }
        }
        if (closed > 0) {
            log.info("Closed {} live sessions whose token expired", closed);
        }
        return closed;
    }

    public int open() {
        return sessions.size();
    }
}
