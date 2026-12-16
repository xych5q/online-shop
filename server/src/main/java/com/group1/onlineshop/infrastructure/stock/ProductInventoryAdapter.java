package com.group1.onlineshop.infrastructure.stock;

import com.group1.onlineshop.domain.port.InventoryPort;
import com.group1.onlineshop.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 售后库存端口适配器：委托 ProductService 回补库存，不调用在售状态刷新。
 */
@Component
@RequiredArgsConstructor
public class ProductInventoryAdapter implements InventoryPort {

    private final ProductService productService;

    @Override
    public void restoreStockForAfterSale(long productId, int quantity) {
        productService.restoreStockForAfterSale(productId, quantity);
    }
}
