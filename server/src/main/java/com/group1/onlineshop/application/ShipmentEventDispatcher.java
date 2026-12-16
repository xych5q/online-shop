package com.group1.onlineshop.application;

import com.group1.onlineshop.domain.event.ShipmentStatusChangedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 物流状态事件处理器（迭代 4 · L4-1；SRS §7：事件与状态变更一起产生，独立事务处理）。
 *
 * <p>聚合通过 {@code pullEvents()} 取出事件，应用服务保存后调用本处理器；
 * 本处理器以 {@code REQUIRES_NEW} 独立事务执行，失败不回滚物流状态。
 * 本期先落审计日志，后续可在此接通知/订单联动消费者。
 */
@Slf4j
@Component
public class ShipmentEventDispatcher {

    /** 独立事务处理单条物流状态事件 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handle(ShipmentStatusChangedEvent event) {
        log.info("[ShipmentStatusChanged] shipmentId={}, orderId={}, {} -> {}, operator={}, occurredAt={}",
                event.shipmentId(), event.orderId(), event.from(), event.to(),
                event.operator(), event.occurredAt());
    }
}
