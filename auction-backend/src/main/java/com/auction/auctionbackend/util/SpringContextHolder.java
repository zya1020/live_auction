package com.auction.auctionbackend.util;

import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

/**
 * Static accessor for the Spring {@link ApplicationContext}. Provided for code
 * paths that live outside the DI graph (e.g., domain services invoking other
 * domain services, scheduled tasks, infrastructure adapters). Plan Task 2.3
 * uses this to fetch {@code RedissonClient} from inside the bidding pipeline.
 */
@Component
public class SpringContextHolder implements ApplicationContextAware {

    private static ApplicationContext context;

    @Override
    public void setApplicationContext(ApplicationContext ctx) throws BeansException {
        context = ctx;
    }

    public static <T> T getBean(Class<T> clazz) {
        if (context == null) throw new IllegalStateException("Spring context not initialized");
        return context.getBean(clazz);
    }
}
