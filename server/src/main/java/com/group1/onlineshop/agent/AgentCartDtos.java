package com.group1.onlineshop.agent;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Agent+ 阶段 2 Cart 接口的请求 / 响应 DTO（ACP 协议 4.1）。
 *
 * <p>请求体 {@code line_items} 只接受 {@code {id, quantity}}（协议约定，见设计文档 5.6）；
 * {@code buyer} 为 {@code {id,name,email,phone}} 四字段，均可选。
 */
public final class AgentCartDtos {

    private AgentCartDtos() {
    }

    /** 创建 / 全量替换请求。 */
    public record CartRequest(
            List<LineItemRef> line_items,
            BuyerRef buyer
    ) {
    }

    /** {@code line_items[].item} 的商品引用：{@code id}（字符串）、{@code quantity}（正整数）。 */
    public record LineItemRef(
            String id,
            Integer quantity
    ) {
    }

    /** {@code buyer} 四字段，均可选。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BuyerRef(
            String id,
            String name,
            String email,
            String phone
    ) {
    }

    /** 响应里的 {@code line_items[]}：{@code item} 至少含 id/name/unit_amount，外加 quantity 与 subtotal。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LineItemResponse(
            String id,
            Map<String, Object> item,
            Integer quantity,
            List<TotalsEntry> totals
    ) {
    }

    /** {@code totals[]}：type 为 subtotal / total，amount 单位「分」。 */
    public record TotalsEntry(
            String type,
            Long amount
    ) {
    }

    /** 创建（201）响应：id、line_items、buyer、currency、totals、continue_url、expires_at。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CartResponse(
            String id,
            List<LineItemResponse> line_items,
            Map<String, Object> buyer,
            String currency,
            List<TotalsEntry> totals,
            String continue_url,
            String expires_at
    ) {
    }
}
