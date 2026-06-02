package com.auction.auctionbackend.domain.order.statemachine;

import com.auction.auctionbackend.domain.order.Order;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.statemachine.config.ObjectStateMachineFactory;
import org.springframework.statemachine.config.StateMachineFactory;
import org.springframework.statemachine.config.builders.StateMachineConfigBuilder;
import org.springframework.statemachine.config.common.annotation.AnnotationConfigurer;
import org.springframework.util.ClassUtils;

/**
 * Manual {@link FactoryBean} for the order state machine's
 * {@link StateMachineFactory}.
 *
 * <p>This exists because Spring StateMachine 4.0's
 * {@code @EnableStateMachineFactory} registers its factory bean under the
 * hard-coded name {@code "stateMachineFactory"}. We already have one factory
 * for the auction aggregate under that name, so a second
 * {@code @EnableStateStateMachineFactory} would either fail to register (with
 * override disabled) or replace the auction factory (with override enabled),
 * breaking one of the two aggregates.</p>
 *
 * <p>The cleanest fix is to write our own FactoryBean for the order aggregate,
 * which Spring registers under a different bean name
 * ({@code "orderStateMachineFactory"}). The FactoryBean internally replicates
 * what {@code StateMachineFactoryConfiguration} does: build a
 * {@link StateMachineConfigBuilder}, apply the
 * {@link OrderStateMachineConfig} configurer to it, then build the
 * {@link ObjectStateMachineFactory} via {@code StateMachineFactory.create}.</p>
 */
public class OrderStateMachineFactoryBean
        implements FactoryBean<StateMachineFactory<Order.Status, Order.Event>>,
                   BeanFactoryAware, BeanClassLoaderAware, InitializingBean {

    private final StateMachineConfigBuilder<Order.Status, Order.Event> builder =
        new StateMachineConfigBuilder<>();

    private BeanFactory beanFactory;
    private ClassLoader classLoader;
    private StateMachineFactory<Order.Status, Order.Event> factory;

    @Override
    public StateMachineFactory<Order.Status, Order.Event> getObject() {
        return factory;
    }

    @Override
    public Class<?> getObjectType() {
        return StateMachineFactory.class;
    }

    @Override
    public boolean isSingleton() {
        return true;
    }

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        this.beanFactory = beanFactory;
    }

    @Override
    public void setBeanClassLoader(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void afterPropertiesSet() throws Exception {
        // Resolve the order configurer (a Spring-managed bean) and apply it to
        // the builder. Mirrors what StateMachineFactoryConfiguration does for
        // @EnableStateMachineFactory, except the configurer is looked up by
        // class rather than by Spring config-class metadata.
        Class<?> configurerClass = ClassUtils.forName(
            OrderStateMachineConfig.class.getName(), classLoader);
        AnnotationConfigurer configurer =
            (AnnotationConfigurer) beanFactory.getBean(configurerClass);
        builder.apply(configurer);

        // Build the actual factory instance (ObjectStateMachineFactory).
        ObjectStateMachineFactory<Order.Status, Order.Event> raw =
            StateMachineFactory.create(builder);
        this.factory = raw;
    }
}
