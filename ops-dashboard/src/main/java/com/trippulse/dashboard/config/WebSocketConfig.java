package com.trippulse.dashboard.config;

import com.trippulse.dashboard.adapter.in.ws.ExpiringSessions;
import com.trippulse.dashboard.adapter.in.ws.StompAuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * STOMP over a plain WebSocket at {@code /ws} (every current browser has WebSocket; no SockJS
 * fallback to maintain). The in-memory simple broker is enough: there is one topic, and each
 * dashboard instance builds its own view from Kafka, so instances need no shared broker.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final DashboardProperties properties;
    private final StompAuthInterceptor auth;
    private final ExpiringSessions sessions;
    private final TaskScheduler heartbeats;

    WebSocketConfig(DashboardProperties properties, StompAuthInterceptor auth, ExpiringSessions sessions,
                    TaskScheduler stompHeartbeatScheduler) {
        this.properties = properties;
        this.auth = auth;
        this.sessions = sessions;
        this.heartbeats = stompHeartbeatScheduler;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Same-origin is always allowed; these are extra origins (the Vite dev server).
        registry.addEndpoint("/ws").setAllowedOriginPatterns(properties.allowedOrigins().toArray(String[]::new));
        registry.setErrorHandler(new AccessDeniedErrors());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic")
                .setHeartbeatValue(new long[]{10_000, 10_000})
                .setTaskScheduler(heartbeats);
        registry.setApplicationDestinationPrefixes("/app");
        // Deltas must reach each browser in version order.
        registry.setPreservePublishOrder(true);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(auth);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.setMessageSizeLimit(16 * 1024)          // inbound: a CONNECT frame with a token
                .setSendBufferSizeLimit(4 * 1024 * 1024)     // a browser that falls this far behind is dropped
                .setSendTimeLimit(15_000)
                .setTimeToFirstMessage(10_000)               // CONNECT must follow the handshake promptly
                .addDecoratorFactory(sessions);
    }

    /**
     * Spring wraps an interceptor's exception, so the ERROR frame would say "Failed to send message
     * to ExecutorSubscribableChannel". A refusal is sent with its own reason instead ("invalid
     * token", "token expired"), which tells the browser to ask the person to sign in again.
     */
    static final class AccessDeniedErrors extends StompSubProtocolErrorHandler {

        @Override
        public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
            Throwable cause = ex;
            while (cause != null && !(cause instanceof AccessDeniedException)) {
                cause = cause.getCause();
            }
            if (cause == null) {
                return super.handleClientMessageProcessingError(clientMessage, ex);
            }
            StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
            error.setMessage(cause.getMessage());
            error.setLeaveMutable(true);
            return MessageBuilder.createMessage(new byte[0], error.getMessageHeaders());
        }
    }
}
