package com.group1.onlineshop.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 配送单持久化对象（迭代 4 · L4-1；infrastructure 层，仅仓储实现使用）。
 *
 * <p>与 {@code domain.aggregate.Shipment} 双向映射；domain 层不依赖本类。
 * 一单一发货：{@code order_id} 唯一。
 */
@Data
@Entity
@Table(name = "shipment",
        uniqueConstraints = @UniqueConstraint(name = "uk_shipment_order", columnNames = "order_id"))
public class ShipmentPO {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    /** 快递公司枚举名：SF / ZHONGTO / YUANTO */
    @Column(nullable = false, length = 20)
    private String carrier;

    @Column(name = "tracking_no", nullable = false, length = 40)
    private String trackingNo;

    @Column(name = "tracking_no_modified", nullable = false)
    private boolean trackingNoModified;

    /** 物流状态枚举名：PICKED / IN_TRANSIT / OUT_FOR_DELIVERY / DELIVERED */
    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
