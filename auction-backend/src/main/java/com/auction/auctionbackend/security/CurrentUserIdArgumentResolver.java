package com.auction.auctionbackend.security;

import com.auction.auctionbackend.error.BusinessException;
import com.auction.auctionbackend.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Reads {@code currentUserId} from the request attribute that
 * {@link RestAuthInterceptor} populated after parsing the JWT. WebSocket
 * handlers use a separate path (ChannelInterceptor populates the message
 * header) and do not flow through this resolver. A missing value with
 * {@code @CurrentUser(required = true)} raises {@link ErrorCode#JWT_MISSING}.
 */
@Component
public class CurrentUserIdArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(CurrentUser.class)
            && parameter.getParameterType().equals(Long.class);
    }

    @Override
    public Object resolveArgument(MethodParameter parameter,
                                  ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest,
                                  WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        // 优先级：request attribute（RestAuthInterceptor 已注入）
        Long userId = (Long) request.getAttribute("currentUserId");
        if (userId != null) return userId;

        CurrentUser annotation = parameter.getParameterAnnotation(CurrentUser.class);
        if (annotation != null && annotation.required()) {
            throw new BusinessException(ErrorCode.JWT_MISSING);
        }
        return null;
    }
}
