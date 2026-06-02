package com.auction.auctionbackend.domain.order;

import com.auction.auctionbackend.domain.order.dto.OrderResponse;
import com.auction.auctionbackend.error.ApiResponse;
import com.auction.auctionbackend.security.CurrentUser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Buyer-facing endpoints for the {@link Order} aggregate.
 *
 * <p>The only operation exposed right now is the simulated payment triggered
 * by the winning bidder once the auction ends. The order creation path is
 * not exposed here — orders are materialised automatically by
 * {@link OrderService#createOnAuctionEnd(Long)} when the auction transitions
 * to {@code ENDED} (Task 3.1).</p>
 *
 * <p>Authentication: the {@code @CurrentUser} argument is resolved from the
 * JWT bearer token by {@code RestAuthInterceptor + CurrentUserIdArgumentResolver},
 * so callers do not need to send {@code X-User-Id} explicitly.</p>
 */
@RestController
@RequestMapping("/api/order")
public class OrderController {

    @Autowired
    private OrderService orderService;

    /**
     * Pay the buyer's winning order. The order must be in {@code PENDING} and
     * owned by the caller; the wallet's {@code frozenBalance} is debited by
     * the order's {@code finalPrice} and an {@code OrderPaidEvent} is published
     * (the state machine then chains the order to {@code CLOSED}).
     *
     * @param id     the order id
     * @param userId the buyer (resolved from the JWT by {@code @CurrentUser})
     */
    @PostMapping("/{id}/pay")
    public ApiResponse<OrderResponse> pay(@PathVariable Long id, @CurrentUser Long userId) {
        Order paid = orderService.pay(id, userId);
        return ApiResponse.ok(OrderResponse.from(paid));
    }
}
