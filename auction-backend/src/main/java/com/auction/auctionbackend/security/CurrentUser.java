package com.auction.auctionbackend.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Inject the current user id into a controller method parameter. The value is
 * resolved by {@link CurrentUserIdArgumentResolver} from the request attribute
 * that {@link RestAuthInterceptor} sets after parsing the JWT. When
 * {@code required} is true (default) a missing user id raises
 * {@code ErrorCode.JWT_MISSING}.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CurrentUser {
    boolean required() default true;
}
