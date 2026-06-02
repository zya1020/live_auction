package com.auction.auctionbackend.ws;

import com.auction.auctionbackend.domain.bid.BidService;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.ws.dto.BidMessage;
import com.auction.auctionbackend.ws.dto.BidResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;

import java.security.Principal;

/**
 * STOMP entry point for live bids (plan Task 2.3, design §8.1).
 *
 * <p><b>Return type is {@code void}.</b> Room-level broadcasts (BID, EXTEND,
 * HIT_MAX) flow through Redis Pub/Sub from inside {@link BidService#bid} and
 * are fanned out to STOMP {@code /topic/auction/{id}} by
 * {@code WsBroadcastListener} (Task 2.4). Returning the broadcast here would
 * (a) only deliver it to the local node, breaking the cross-node requirement
 * (decision 11) and (b) cause the broker to push it back to the originating
 * sender, doubling the event on the bidding client.
 *
 * <p><b>Error path.</b> Domain rejections (insufficient wallet, debounce,
 * auction not active, ...) are pushed to the bidder's private
 * {@code /user/queue/errors} destination via {@link SimpMessagingTemplate}.
 * The user destination prefix is configured by Spring's
 * {@code DefaultUserDestinationResolver} which maps
 * {@code convertAndSendToUser(userId, "/queue/errors", ...)} onto
 * {@code /user/{userId}/queue/errors} on the broker.
 *
 * <p><b>Authentication.</b> The {@code userId} is sourced exclusively from the
 * STOMP {@link Principal} populated by {@link UserIdChannelInterceptor} — it
 * is never read from {@code BidMessage} (design §7.1 invariant).
 */
@Controller
public class BidController {

    private static final Logger log = LoggerFactory.getLogger(BidController.class);

    @Autowired
    private BidService bidService;

    @Autowired
    private SimpMessagingTemplate stomp;

    /**
     * Handle a bid sent to {@code /app/auction/{auctionId}/bid}.
     */
    @MessageMapping("/auction/{auctionId}/bid")
    public void bid(@DestinationVariable Long auctionId,
                    BidMessage msg,
                    Principal principal) {
        if (principal == null) {
            log.warn("Bid rejected: missing Principal (interceptor not configured?) auctionId={}", auctionId);
            return;
        }
        if (msg == null || msg.getPrice() == null) {
            stomp.convertAndSendToUser(
                principal.getName(),
                "/queue/errors",
                BidResponse.error(com.auction.auctionbackend.error.ErrorCode.PARAM_MISSING.getCode(),
                    "出价 price 字段必填"));
            return;
        }
        Long userId;
        try {
            userId = Long.valueOf(principal.getName());
        } catch (NumberFormatException nfe) {
            log.error("Principal name is not numeric: {}", principal.getName());
            stomp.convertAndSendToUser(
                principal.getName(),
                "/queue/errors",
                BidResponse.error(com.auction.auctionbackend.error.ErrorCode.PARAM_INVALID.getCode(),
                    "principal 不可解析"));
            return;
        }
        try {
            bidService.bid(auctionId, userId, msg.getPrice());
        } catch (BusinessException e) {
            log.warn("Bid rejected: auctionId={}, userId={}, code={}, msg={}",
                auctionId, userId, e.getErrorCode().getCode(), e.getMessage());
            stomp.convertAndSendToUser(
                userId.toString(),
                "/queue/errors",
                BidResponse.error(e.getErrorCode().getCode(), e.getMessage(), auctionId, userId));
        }
    }
}
