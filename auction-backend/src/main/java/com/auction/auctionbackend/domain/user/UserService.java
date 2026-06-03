package com.auction.auctionbackend.domain.user;

import com.auction.auctionbackend.domain.user.dto.LoginRequest;
import com.auction.auctionbackend.domain.user.dto.LoginResponse;
import com.auction.auctionbackend.domain.user.dto.RegisterRequest;
import com.auction.auctionbackend.domain.wallet.Wallet;
import com.auction.auctionbackend.domain.wallet.WalletRepository;
import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import com.auction.auctionbackend.util.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * User lifecycle (register / login / lookup).
 *
 * <p>Registration is the only place that creates a {@link Wallet} — every
 * authenticated user starts with {@value #INITIAL_BALANCE} yuan to make the
 * demo immediately interactive. Login is phone-only (no password) per the
 * training-camp scope; a real deployment would gate on OTP or a hashed secret.
 */
@Service
public class UserService {

    @Autowired UserRepository userRepository;
    @Autowired WalletRepository walletRepository;
    @Autowired JwtUtil jwt;

    private static final BigDecimal INITIAL_BALANCE = new BigDecimal("10000");

    @Transactional
    public LoginResponse register(RegisterRequest req) {
        userRepository.findByPhone(req.getPhone()).ifPresent(u -> {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "手机号已注册");
        });
        User u = new User();
        u.setPhone(req.getPhone());
        u.setNickname(req.getNickname());
        u.setRole(User.Role.BIDDER);
        u = userRepository.save(u);

        Wallet w = new Wallet();
        w.setUserId(u.getId());
        w.setBalance(INITIAL_BALANCE);
        w.setFrozenBalance(BigDecimal.ZERO);
        w.setVersion(0);
        walletRepository.save(w);

        return new LoginResponse(u.getId(), jwt.generate(u.getId(), u.getRole().name()));
    }

    public LoginResponse login(LoginRequest req) {
        User u = userRepository.findByPhone(req.getPhone())
            .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在"));
        return new LoginResponse(u.getId(), jwt.generate(u.getId(), u.getRole().name()));
    }

    public User getById(Long id) {
        return userRepository.findById(id)
            .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
    }
}
