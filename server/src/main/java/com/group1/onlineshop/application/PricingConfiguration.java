package com.group1.onlineshop.application;

import com.group1.onlineshop.domain.service.FirstOrderDiscount;
import com.group1.onlineshop.domain.service.OrderPricingService;
import com.group1.onlineshop.domain.service.ShippingFeeService;
import com.group1.onlineshop.domain.valueobject.Money;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;

/**
 * 个性化定价装配（迭代 4 · L4-4）。
 *
 * <p>domain 层保持零 Spring 注解，纯领域服务在此装配为 Bean；
 * 运费门槛/金额与首单立减额从配置读取，默认 100 / 8 / 10（SRS FR-X1、FR-X5）。
 * 卖家后台可配的持久化界面不在 L4-4 范围，当前用应用配置项承载。
 */
@Configuration
public class PricingConfiguration {

    @Bean
    public ShippingFeeService shippingFeeService(
            @Value("${app.shipping.free-threshold:100}") BigDecimal freeThreshold,
            @Value("${app.shipping.fee:8}") BigDecimal fee) {
        return new ShippingFeeService(Money.of(freeThreshold.toPlainString()), Money.of(fee.toPlainString()));
    }

    @Bean
    public FirstOrderDiscount firstOrderDiscount(
            @Value("${app.pricing.first-order-discount:10}") BigDecimal amount) {
        return new FirstOrderDiscount(Money.of(amount.toPlainString()));
    }

    @Bean
    public OrderPricingService orderPricingService(ShippingFeeService shippingFeeService,
                                                   FirstOrderDiscount firstOrderDiscount) {
        return new OrderPricingService(shippingFeeService, firstOrderDiscount);
    }
}
