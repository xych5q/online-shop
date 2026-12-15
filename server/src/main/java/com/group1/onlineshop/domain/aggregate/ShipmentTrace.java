package com.group1.onlineshop.domain.aggregate;

import com.group1.onlineshop.domain.valueobject.ShipmentStatus;

import java.time.LocalDateTime;

/**
 * 物流轨迹（迭代 4 · L4-1，SRS FR-L4「状态变更与轨迹保留」）。
 *
 * <p>Shipment 聚合内的只读记录：每次状态推进追加一条，签收后仍保留可查。
 */
public record ShipmentTrace(
        ShipmentStatus status,
        String label,
        LocalDateTime changedAt,
        String operator) {
}
