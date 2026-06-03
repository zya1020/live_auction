package com.auction.auctionbackend.security;

import com.auction.auctionbackend.error.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.ServletWebRequest;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Unit_CurrentUserIdArgumentResolverTest {

    private final CurrentUserIdArgumentResolver resolver = new CurrentUserIdArgumentResolver();

    @Test
    void resolves_userId_from_request_attribute() throws Exception {
        Method m = Sample.class.getMethod("handle", Long.class);
        MethodParameter param = new MethodParameter(m, 0);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute("currentUserId", 10001L);
        NativeWebRequest webRequest = new ServletWebRequest(req);

        Object result = resolver.resolveArgument(param, null, webRequest, null);
        assertThat(result).isEqualTo(10001L);
    }

    @Test
    void throws_jwt_missing_when_required_and_no_attribute() throws Exception {
        Method m = Sample.class.getMethod("handle", Long.class);
        MethodParameter param = new MethodParameter(m, 0);
        MockHttpServletRequest req = new MockHttpServletRequest();
        NativeWebRequest webRequest = new ServletWebRequest(req);

        assertThatThrownBy(() -> resolver.resolveArgument(param, null, webRequest, null))
            .isInstanceOf(BusinessException.class);
    }

    static class Sample {
        public void handle(@CurrentUser Long userId) {}
    }
}
