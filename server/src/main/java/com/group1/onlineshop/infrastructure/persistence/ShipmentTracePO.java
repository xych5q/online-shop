package com.group1.onlineshop.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 物流轨迹持久化对象（迭代 4 · L4-1；infrastructure 层）。
 *
 * <p>每次状态推进一条，签收后保留；按 {@code shipment_id} 查询。
 */
@Data
@Entity
@Table(name = "shipment_trace", indexes = @Index(name = "idx_shipment_trace_shipment", columnList = "shipment_id"))
public class ShipmentTracePO {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "shipment_id", nullable = false)
    private Long shipmentId;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(length = 50)
    private String operator;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;
}
