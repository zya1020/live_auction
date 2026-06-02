package com.auction.auctionbackend.domain.user;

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
 *   <li>{@code /{id}/orders} — placeholder, wired up in Task 3.2.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/user")
public class UserController {

    @Autowired UserService userService;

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

    @GetMapping("/{id}/orders")
    public ApiResponse<List<?>> myOrders(@PathVariable Long id) {
        // Real implementation lands in Task 3.2; placeholder returns an empty
        // list so the H5 "我的订单" tab can render without 404s during early
        // development.
        return ApiResponse.ok(List.of());
    }
}
