package com.auction.auctionbackend.config;

import com.auction.auctionbackend.ws.TraceIdInterceptor;
import com.auction.auctionbackend.ws.UserIdChannelInterceptor;
import com.auction.auctionbackend.ws.WebSocketAuthInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP-over-WebSocket configuration (design §7.1, plan decision 4).
 *
 * <ul>
 *   <li>Endpoint: {@code /ws/auction} — JWT validated by
 *       {@link WebSocketAuthInterceptor} at handshake.</li>
 *   <li>Simple in-memory broker on {@code /topic} — Phase 2 ships a single-node
 *       broadcast path; Task 2.4 fans messages out to other nodes via Redis
 *       Pub/Sub.</li>
 *   <li>Application destinations under {@code /app} for {@code @MessageMapping}
 *       controllers (BidController lands in Task 2.3).</li>
 *   <li>{@link UserIdChannelInterceptor} elevates the authenticated userId from
 *       the session attributes to the message {@code Principal}.</li>
 *   <li>{@link TraceIdInterceptor} copies the STOMP {@code traceId} native
 *       header (design §11.3) into SLF4J MDC for the lifetime of the frame so
 *       every log line is JSON-tagged with the same trace id.</li>
 * </ul>
 *
 * <p>Allowed origins use {@code *} for development; production deployment must
 * tighten via configuration (left for a later task).
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Autowired WebSocketAuthInterceptor authInterceptor;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws/auction")
            .addInterceptors(authInterceptor)
            .setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        // Order matters: TraceIdInterceptor first so MDC is populated before
        // UserIdChannelInterceptor (and any downstream @MessageMapping handler)
        // runs.
        registration.interceptors(new TraceIdInterceptor(), new UserIdChannelInterceptor());
    }
}
