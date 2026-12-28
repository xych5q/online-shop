package com.group1.onlineshop.domain.port;

import java.math.BigDecimal;

/**
 * 智能体商品解析端口（迭代 5 · Agent+ 阶段 3，L5-1/L5-2 提供实现、W5-1 调用）。
 *
 * <p>ACP 请求 {@code line_items[].id} 是 feed 的字符串商品 id（如 P-1002 / SKU 变体 id），
 * 库内 {@code product.id} 为 Long。本端口把 feed id 解析为库内商品快照，供 W5-1 创建/更新
 * 结算会话时按 T10 锁价（unit_price 写入会话明细），并校验商品存在与在售。
 *
 * <p>注意（§5.5）：创建/更新会话<b>不碰库存</b>，库存充足性留待 W5-2 complete 时由
 * {@link AgentInventoryPort} 直扣校验；本端口只读当前价、名称与在售状态。
 */
public interface AgentProductPort {

    /** 按 feed id 解析商品快照；商品不存在时抛 AgentException(PRODUCT_NOT_FOUND, 404)。 */
    ProductSnapshot resolve(String feedId);

    /**
     * 商品快照。
     *
     * @param feedId    feed 字符串 id（回填权威响应 line_items[].id）
     * @param productId 库内 Long id（供 complete 调库存扣减）
     * @param name      商品名快照
     * @param price     当前单价（元，BigDecimal；锁价据此写入会话）
     * @param onSale    是否在售（下架商品不可结算）
     */
    record ProductSnapshot(String feedId, long productId, String name, BigDecimal price, boolean onSale) {
    }
}
