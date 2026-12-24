package com.group1.onlineshop.agent;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * Agent+ 阶段 2 购物车（ACP 协议 {@code /carts}）聚合实体。
 *
 * <p>与原有 Web 端 {@code /api/cart}（按账号、走 {@code CartItem} 表）<b>完全独立</b>：
 * ACP Cart 是无状态购物篮，按协议生成的 {@code cart_xxx} 字符串 id 访问，不绑定买家账号、
 * 不触发支付、不扣库存、无状态机；价格是估算值。
 *
 * <p>协议字段（设计文档 4.1）：
 * <ul>
 *   <li>{@code line_items}：JSON 存储，每项含 {@code item}{id,name,unit_amount} 与 {@code quantity}；</li>
 *   <li>{@code buyer}：{@code {id,name,email,phone}} 四字段，均可选；</li>
 *   <li>{@code currency}：ISO 4217，本组用 {@code CNY}；</li>
 *   <li>{@code expires_at}：创建后 24 小时，过期访问返 {@code 404 CART_NOT_FOUND}，更新不续期（T8）；</li>
 *   <li>{@code continue_url}：返回时由 Service 依据 {@code base-url} 与 cart id 动态拼接（T6），不落库。</li>
 * </ul>
 *
 * <p>line_items 与 buyer 以 JSON 文本落库（复用 {@code @Lob} 先例），避免为协议结构额外建关联表；
 * 序列化 / 反序列化由 {@link AgentCartService} 通过 Jackson 完成。
 */
@Data
@Entity
@Table(name = "agent_cart")
public class AgentCart {

    public enum Status {
        /** 有效（创建后至 24h 过期） */
        ACTIVE,
        /** 已取消（cancel 后置此态，之后访问返 404） */
        CANCELED
    }

    /** 协议购物车 id，形如 {@code cart_<随机>}，全局唯一 */
    @Id
    @Column(length = 64, nullable = false)
    private String id;

    /** line_items JSON：{@code [{item:{id,name,unit_amount},quantity}]} */
    @Lob
    @Column(nullable = false)
    private String lineItemsJson;

    /** buyer JSON：{@code {id,name,email,phone}}，可空对象 */
    @Lob
    @Column
    private String buyerJson;

    @Column(nullable = false, length = 8)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.ACTIVE;

    /** 过期时间：创建后 24 小时，不随更新续期 */
    @Column(nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();
}
