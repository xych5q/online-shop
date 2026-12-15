package com.group1.onlineshop.service;

import com.group1.onlineshop.domain.valueobject.Money;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 订单域只读查询服务（迭代 4 · 累计消费实时汇总）。
 *
 * <p><b>用途</b>：供林初俊 L4-4 个性化领域服务计算会员等级。本服务只回答「该买家累计成交了多少钱」
 * 这一事实，<b>不含任何等级分档规则</b>——分档仍由 {@code MemberLevel.fromTotalSpent(totalSpent)} 负责，
 * 门槛默认值（5000 / 1000）由个性化域按其 DDD 清单维护，订单域不重复定义。
 *
 * <p><b>口径</b>（SRS 未细化，订单域定稿并写入接口设计 v4）：
 * <ul>
 *   <li>只算 {@link Order.Status#COMPLETED}（客户确认收货后的交易完成终态）；已支付未完成、已取消均不计；</li>
 *   <li>金额取 {@code totalAmount}（实付 = 商品金额 + 运费 − 折扣），与 SRS §4.4 实付口径一致；</li>
 *   <li>无符合条件订单返回 {@link Money#ZERO}，不返回 null；</li>
 *   <li>售后退款不回退累计消费（SRS 未要求；COMPLETED 为终态不可取消，售后单独立事务）；</li>
 *   <li>数据实时从订单表汇总，不在 Buyer 上冗余 totalSpent 字段，故不存在字段与订单对不上。</li>
 * </ul>
 *
 * <p><b>边界</b>：不改 Buyer 实体、不动订单状态机、不碰计价逻辑；仓储只负责取数，口径在
 * {@link #sumOf(List)} 纯函数中唯一定义，便于离线单测。
 */
@Service
@RequiredArgsConstructor
public class OrderQueryService {

    private final OrderRepository orderRepository;

    /**
     * 按买家汇总已完成订单的累计实付金额。只读、无副作用。
     *
     * @param buyerId 买家账号 id；为 null 时按无订单处理，返回 {@link Money#ZERO}
     * @return 累计消费金额
     */
    @Transactional(readOnly = true)
    public Money sumCompletedSpent(Long buyerId) {
        if (buyerId == null) {
            return Money.ZERO;
        }
        List<Order> orders = orderRepository.findAllByBuyerIdAndStatus(buyerId, Order.Status.COMPLETED);
        return sumOf(orders);
    }

    /**
     * 汇总口径的唯一实现（纯函数，不依赖 Spring / 数据库，可离线单测）。
     *
     * <p>只累加状态为 COMPLETED 且 totalAmount 非空的订单；空集合、全不匹配或 null 均返回
     * {@link Money#ZERO}。状态过滤在此再校验一次是防御性的——即便仓储查询条件被改动，
     * 口径也不会被放宽。
     */
    public static Money sumOf(List<Order> orders) {
        if (orders == null || orders.isEmpty()) {
            return Money.ZERO;
        }
        Money total = Money.ZERO;
        for (Order order : orders) {
            if (order == null || order.getStatus() != Order.Status.COMPLETED
                    || order.getTotalAmount() == null) {
                continue;
            }
            total = total.add(new Money(order.getTotalAmount()));
        }
        return total;
    }
}
