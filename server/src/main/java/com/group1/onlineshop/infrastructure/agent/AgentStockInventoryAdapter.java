package com.group1.onlineshop.infrastructure.agent;

import com.group1.onlineshop.domain.port.AgentInventoryPort;
import com.group1.onlineshop.domain.port.StockLine;
import com.group1.onlineshop.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 智能体库存端口适配器（迭代 5 · Agent+ 阶段 3，W5-2）。
 *
 * <p>衔接林初俊 L5-3 的 {@link ProductService#deductForAgent(List)}：把本域
 * {@link StockLine} 转为 {@code com.group1.onlineshop.service.StockLine} 后委托原子扣减；
 * 事务传播 MANDATORY，由 {@code CheckoutCompletionService.complete} 统一提交/回滚。
 * 失败抛 {@link com.group1.onlineshop.exception.StockNotEnoughException}，
 * 由 {@code CheckoutSessionController.complete} 在事务边界外映射为 ACP 错误对象。
 */
@Component
@RequiredArgsConstructor
public class AgentStockInventoryAdapter implements AgentInventoryPort {

    private final ProductService productService;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deductForAgent(List<StockLine> lines) {
        List<com.group1.onlineshop.service.StockLine> serviceLines = lines.stream()
                .map(line -> new com.group1.onlineshop.service.StockLine(line.productId(), line.quantity()))
                .toList();
        productService.deductForAgent(serviceLines);
    }
}
