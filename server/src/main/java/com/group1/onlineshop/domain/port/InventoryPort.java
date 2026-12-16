package com.group1.onlineshop.domain.port;

/**
 * 售后库存回补端口（C.3.4-3）。
 *
 * <p>仅在商家把售后结果录为「退货」时按件回补；回补后不自动恢复在售，
 * 不改变商品原有上下架/下架原因。
 */
public interface InventoryPort {

    void restoreStockForAfterSale(long productId, int quantity);
}
