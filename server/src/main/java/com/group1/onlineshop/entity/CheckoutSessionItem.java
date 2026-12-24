package com.group1.onlineshop.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 结算会话明细（迭代 5 · Agent+ 阶段 3，王振涛 W5-1）。
 *
 * <p>与 {@link OrderItem} 不同，本明细<b>锁价</b>（T10）：创建会话时按当时商品价把
 * {@code unitPrice} 写入，complete 按锁定价生成订单，商品后续调价不影响已有会话。
 * 展示名 {@code productName} 同样在会话创建时快照，避免商品改名导致会话响应漂移。
 *
 * <p>不建数据库外键（沿用本项目 id 引用风格）：{@code sessionId} 指向 CheckoutSession、
 * {@code productId} 指向 Product，有效性由应用层保证。
 */
@Data
@Entity
@Table(name = "checkout_session_item")
public class CheckoutSessionItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属会话 id（CheckoutSession.id） */
    @Column(nullable = false, length = 64)
    private String sessionId;

    /** ACP 侧商品 id（feed 的字符串 id，如 P-1002 / SKU 变体 id；权威响应回填用） */
    @Column(nullable = false, length = 64)
    private String feedId;

    /** 商品 id（Product.id，ACP line_items[].id 映射后的库内 Long） */
    @Column(nullable = false)
    private Long productId;

    /** 商品名快照（会话创建时取） */
    @Column(nullable = false, length = 100)
    private String productName;

    /** 数量（正整数） */
    @Column(nullable = false)
    private Integer quantity;

    /** 锁定的商品单价（元，T10） */
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPrice;

    /** 行小计 = unitPrice × quantity（元） */
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal lineTotal;
}
