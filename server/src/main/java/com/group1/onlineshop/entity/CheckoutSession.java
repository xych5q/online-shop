package com.group1.onlineshop.entity;

import com.group1.onlineshop.exception.OrderStateException;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * ACP 结算会话（迭代 5 · Agent+ 阶段 3，王振涛 W5-1/W5-2/W5-3）。
 *
 * <p>接口层状态机（与设计文档 §5.4 一致，与订单业务 7 状态机分层、互不混淆）：
 * <pre>
 * IN_PROGRESS --[complete 成功]--> COMPLETED
 * IN_PROGRESS --[cancel]---------> CANCELED
 * </pre>
 * 会话是「结算定稿、下单」的权威载体：创建时按当时商品价锁定 {@code unit_price}
 * 写入 {@link CheckoutSessionItem}（T10），complete 按锁定价生成订单并直扣库存，
 * 生成的订单带 {@code checkout_session_id} 可溯源（T13）。
 *
 * <p>{@code buyerPhone} 是身份锚（§5.2）：complete 时实际必填，已注册归属原账号、
 * 未注册自动建号（董嘉润 D5-1）；{@code buyerId}/{@code buyerName} 仅平台侧追溯，
 * 不作为商城登录名。{@code shipping*} 字段只作为本笔订单发货地址记录在订单上，
 * 不写入地址簿、不设为默认（T11）。
 *
 * <p>金额单位：库内与项目保持一致用「元」（BigDecimal），ACP 接口层一律整数「分」，
 * 由控制器层做分↔元换算。
 */
@Data
@Entity
@Table(name = "checkout_session")
public class CheckoutSession {

    public enum Status {
        IN_PROGRESS,
        COMPLETED,
        CANCELED
    }

    /** 会话 id，业务生成（如 cs_yyyyMMddHHmmssSSS + 序号），供平台按 id 引用 */
    @Id
    @Column(nullable = false, length = 64)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.IN_PROGRESS;

    /** ISO 4217，课程用 CNY */
    @Column(nullable = false, length = 10)
    private String currency = "CNY";

    /** 平台 buyer 标识，仅追溯用 */
    @Column(length = 80)
    private String buyerId;

    @Column(length = 80)
    private String buyerName;

    /** 身份锚：手机号，complete 时实际必填（§5.2） */
    @Column(length = 40)
    private String buyerPhone;

    /** 本笔订单发货地址（T11，不写入地址簿） */
    @Column(length = 80)
    private String shippingRecipient;

    @Column(length = 40)
    private String shippingPhone;

    @Column(length = 240)
    private String shippingAddress;

    /** 锁价合计（元），由明细的 unit_price × quantity 汇总 */
    @Column(precision = 10, scale = 2)
    private BigDecimal totalAmount = BigDecimal.ZERO;

    /** complete 生成的订单 id，供换 key 重复 complete 返回原订单（T5） */
    @Column
    private Long completedOrderId;

    /** complete 时使用的幂等键，供换 key 冲突判定（T5） */
    @Column(length = 255)
    private String completedIdempotencyKey;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    /** complete 门禁：仅 IN_PROGRESS 可完成；已终态抛 OrderStateException */
    public void requireInProgress() {
        if (status != Status.IN_PROGRESS) {
            throw new OrderStateException("结算会话已不在进行中：" + status);
        }
    }

    /** 标记完成并记录订单与幂等键 */
    public void markCompleted(long orderId, String idempotencyKey) {
        requireInProgress();
        this.status = Status.COMPLETED;
        this.completedOrderId = orderId;
        this.completedIdempotencyKey = idempotencyKey;
    }

    /** 取消会话（仅 IN_PROGRESS 可取消） */
    public void markCanceled() {
        requireInProgress();
        this.status = Status.CANCELED;
    }
}
