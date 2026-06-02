package com.auction.auctionbackend.security;

import com.auction.auctionbackend.util.JwtUtil;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Parses {@code Authorization: Bearer <token>} on every {@code /api/**} request
 * and exposes the user id/role as request attributes for
 * {@link CurrentUserIdArgumentResolver}. Endpoints listed in
 * {@link WebMvcConfig#addInterceptors} (register / login / actuator) bypass this
 * interceptor; a missing or invalid token on protected routes yields 401.
 */
@Component
public class RestAuthInterceptor implements HandlerInterceptor {
    @Autowired JwtUtil jwt;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            // 公开端点（/api/user/register, /api/user/login）放行，其他端点缺 token 报 401
            String path = request.getRequestURI();
            if (path.startsWith("/api/user/register") || path.startsWith("/api/user/login")) {
                return true;
            }
            response.setStatus(401);
            return false;
        }
        try {
            String token = header.substring(7);
            JwtUtil.Claims claims = jwt.parse(token);
            request.setAttribute("currentUserId", claims.userId());
            request.setAttribute("currentRole", claims.role());
            return true;
        } catch (JwtException e) {
            response.setStatus(401);
            return false;
        }
    }
}
