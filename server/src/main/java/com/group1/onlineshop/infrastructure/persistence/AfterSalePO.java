package com.group1.onlineshop.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 售后申请持久化对象（迭代 4 · D4-2；infrastructure 层）。
 *
 * <p>与 {@code domain.aggregate.AfterSale} 双向映射；domain 层不依赖本类。
 */
@Data
@Entity
@Table(name = "after_sale",
        uniqueConstraints = @UniqueConstraint(name = "uk_after_sale_no", columnNames = "after_sale_no"),
        indexes = {
                @Index(name = "idx_after_sale_buyer", columnList = "buyer_id"),
                @Index(name = "idx_after_sale_order_item", columnList = "order_item_id"),
                @Index(name = "idx_after_sale_status", columnList = "status")
        })
public class AfterSalePO {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "after_sale_no", nullable = false, length = 40)
    private String afterSaleNo;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "order_item_id", nullable = false)
    private Long orderItemId;

    @Column(name = "buyer_id", nullable = false)
    private Long buyerId;

    @Column(nullable = false, length = 30)
    private String title;

    @Column(nullable = false, length = 200)
    private String description;

    /** 图片地址/文件名，按行分隔；保留原始顺序。 */
    @Lob
    @Column(name = "image_urls")
    private String imageUrls;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "result_type", length = 20)
    private String resultType;

    @Column(length = 500)
    private String result;

    @Column(nullable = false)
    private boolean accepted;

    @Column(name = "accepted_at")
    private LocalDateTime acceptedAt;

    @Column(name = "accepted_by", length = 80)
    private String acceptedBy;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    @Column(name = "processed_by", length = 80)
    private String processedBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
