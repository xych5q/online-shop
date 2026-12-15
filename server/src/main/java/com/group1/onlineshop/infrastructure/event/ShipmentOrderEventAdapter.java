package com.group1.onlineshop.infrastructure.event;

import com.group1.onlineshop.domain.port.OrderEventPort;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.service.ShipmentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 订单领域事件 → 配送域适配器（迭代 4 · L4-1/L4-2，SRS §7 跨聚合联动）。
 *
 * <p>{@code OrderService.ship} 在订单事务提交后经 {@link OrderEventPort} 发出
 * {@link Order.OrderShippedEvent}；本适配器消费该事件，调用
 * {@link ShipmentService#createFromShippedOrder} 在独立事务创建 Shipment。
 * 其他订单事件仍按原样记录日志。
 *
 * <p>{@code @Primary}：优先于默认的 {@code LoggingOrderEventAdapter}，由配送域接手
 * {@code OrderShippedEvent} 的落库（W4-4 已在端口注释中约定的交接点）。
 */
@Slf4j
@Primary
@Component
@RequiredArgsConstructor
public class ShipmentOrderEventAdapter implements OrderEventPort {

    private final ShipmentService shipmentService;

    @Override
    public void publish(Object event) {
        if (event instanceof Order.OrderShippedEvent shipped) {
            // 事件本身不带操作人；发货由卖家触发，首条轨迹记为 SELLER
            shipmentService.createFromShippedOrder(shipped.orderId(), shipped.carrier(),
                    shipped.trackingNo(), "SELLER");
            return;
        }
        log.info("OrderDomainEvent: {}", event);
    }
}
