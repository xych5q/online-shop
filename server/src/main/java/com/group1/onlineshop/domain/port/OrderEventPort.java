package com.group1.onlineshop.domain.port;

/**
 * 订单领域事件出站端口（迭代 4 · W4-1/W4-4）。
 *
 * <p>聚合在状态变更处把事件写入自身缓冲，应用服务事务提交后 pull 并调用本端口，
 * 不用 Spring Event。配送、支付回补等跨聚合联动在适配器里走独立事务；
 * 当前默认适配器只记录事件，供 L4-1/L4-2 的 Shipment 聚合接手。
 */
public interface OrderEventPort {

    void publish(Object event);
}
