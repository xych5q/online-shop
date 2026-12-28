package com.group1.onlineshop.service;

/**
 * 库存原子动作入参行（L5-3，供 W5-2 complete 调用）。
 *
 * <p>{@code productId} 为 Long（库里 product.id）；列表顺序 = ACP {@code line_items} 顺序，
 * 用于异常里的 {@code lineIndex} 与 {@code $.line_items[i]} 对齐。
 */
public record StockLine(long productId, int quantity) {
}
