package com.group1.onlineshop.infrastructure.event;

import com.group1.onlineshop.domain.port.OrderEventPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 订单领域事件默认出站适配器：事务提交后记录事件，不依赖 Spring Event。
 *
 * <p>OrderShippedEvent 的配送落库由林初俊 L4-1/L4-2 的 Shipment 聚合在独立事务中消费；
 * 这里只保留事件出口与交接点，不代写配送域实现。
 */
@Component
public class LoggingOrderEventAdapter implements OrderEventPort {

    private static final Logger log = LoggerFactory.getLogger(LoggingOrderEventAdapter.class);

    @Override
    public void publish(Object event) {
        log.info("OrderDomainEvent: {}", event);
    }
}
