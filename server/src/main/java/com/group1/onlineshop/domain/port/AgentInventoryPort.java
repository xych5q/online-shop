package com.group1.onlineshop.domain.port;

import java.util.List;

/**
 * 智能体下单库存端口（迭代 5 · Agent+ 阶段 3，L5-3 提供实现、W5-2 调用）。
 *
 * <p>契约见 {@code docs/design/L5-3-W5-2-库存直扣接口契约.md}：
 * <ul>
 *   <li>实现由林初俊 L5-3 提供（委托 {@code ProductService.deductForAgent}），
 *       事务传播 {@code MANDATORY}，不自开事务，事务归 W5-2 的 complete 方法。</li>
 *   <li>内部按 productId 升序加悲观锁；任一商品不存在/已下架/库存不足即抛
 *       {@link com.group1.onlineshop.exception.StockNotEnoughException}，整单回滚，
 *       session 保持 in_progress。异常中的 lineIndex 为原始 line_items 下标。</li>
 *   <li>库存流水 reason 沿用「成交扣减」，维持 ΣchangeAmount = 当前库存。</li>
 * </ul>
 *
 * <p>当前无调用点：ACP session cancel 取消的是未 complete 会话（未扣库存，不回补）；
 * 订单层取消与待支付 24h 超时统一走 {@code OrderService.cancelOrder}，故不声明 restore。
 */
public interface AgentInventoryPort {

    /** 按行原子扣减库存；整单成功或整单回滚，失败抛 StockNotEnoughException。 */
    void deductForAgent(List<StockLine> lines);
}
