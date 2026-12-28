package com.group1.onlineshop.domain.port;

/**
 * 库存扣减行（迭代 5 · Agent+ 阶段 3，L5-3/W5-2 契约）。
 *
 * @param productId 库内商品 id（ACP line_items[].id 映射后的 Long）
 * @param quantity  正整数数量
 */
public record StockLine(long productId, int quantity) {
}
