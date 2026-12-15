package com.group1.onlineshop.domain.event;

import com.group1.onlineshop.domain.valueobject.ShipmentStatus;

import java.time.LocalDateTime;

/**
 * 物流状态变更事件（迭代 4 · L4-1，SRS FR-L4 / §7 领域事件约定）。
 *
 * <p>由 {@code Shipment} 聚合在状态推进时产生，和状态变更写在同一处；
 * 应用服务保存聚合后通过 {@code pullEvents()} 取出，交独立事务处理（不依赖 Spring Event）。
 *
 * @param shipmentId 配送单 id（新建未落库时可能为 null）
 * @param orderId    关联订单 id
 * @param from       变更前状态
 * @param to         变更后状态
 * @param operator   操作人（卖家用户名）
 * @param occurredAt 变更时间
 */
public record ShipmentStatusChangedEvent(
        Long shipmentId,
        Long orderId,
        ShipmentStatus from,
        ShipmentStatus to,
        String operator,
        LocalDateTime occurredAt) {
}
