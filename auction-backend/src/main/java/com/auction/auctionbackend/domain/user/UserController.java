package com.auction.auctionbackend.domain.user;

import com.auction.auctionbackend.domain.order.Order;
import com.auction.auctionbackend.domain.order.OrderRepository;
import com.auction.auctionbackend.domain.order.dto.OrderResponse;
import com.auction.auctionbackend.domain.user.dto.LoginRequest;
import com.auction.auctionbackend.domain.user.dto.LoginResponse;
import com.auction.auctionbackend.domain.user.dto.RegisterRequest;
import com.auction.auctionbackend.error.ApiResponse;
import com.auction.auctionbackend.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Public user endpoints under {@code /api/user}.
 *
 * <p>Auth model:
 * <ul>
 *   <li>{@code /register} and {@code /login} — no token, allowlisted by
 *       {@link com.auction.auctionbackend.security.WebMvcConfig}.</li>
 *   <li>{@code /me} — uses {@link CurrentUser} so the user id is supplied
 *       by {@link com.auction.auctionbackend.security.RestAuthInterceptor} after
 *       JWT validation, not by a query string or header.</li>
 *   <li>{@code /{id}} — public read so the H5 profile page can render.</li>
 *   <li>{@code /{id}/orders} — returns the buyer's order history in
 *       descending {@code createdAt} order (Task 3.2 + Gap 3).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/user")
public class UserController {

    @Autowired UserService userService;

    @Autowired OrderRepository orderRepository;

    @PostMapping("/register")
    public ApiResponse<LoginResponse> register(@RequestBody @Valid RegisterRequest req) {
        return ApiResponse.ok(userService.register(req));
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@RequestBody @Valid LoginRequest req) {
        return ApiResponse.ok(userService.login(req));
    }

    @GetMapping("/me")
    public ApiResponse<User> me(@CurrentUser Long userId) {
        return ApiResponse.ok(userService.getById(userId));
    }

    @GetMapping("/{id}")
    public ApiResponse<User> get(@PathVariable Long id) {
        return ApiResponse.ok(userService.getById(id));
    }

    /**
     * List every order belonging to the buyer, newest first. The repository
     * sort key matches the table index ({@code idx_order_buyer_id_created_at})
     * so this query stays index-only even for power buyers with hundreds of
     * orders. Returns {@link OrderResponse} projections rather than the raw
     * {@link Order} entity to keep internal-only columns (audit timestamps,
     * payment intent ids) out of the JSON payload.
     */
    @GetMapping("/{id}/orders")
    public ApiResponse<List<OrderResponse>> myOrders(@PathVariable Long id) {
        List<Order> orders = orderRepository.findByBuyerIdOrderByCreatedAtDesc(id);
        return ApiResponse.ok(orders.stream().map(OrderResponse::from).toList());
    }
}
