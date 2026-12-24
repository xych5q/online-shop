package com.group1.onlineshop.agent;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Agent+ 阶段 2 购物车仓储。
 *
 * <p>只按协议 id 取购物车；购物车无账号归属，无需按买家查询。过期 / 取消均体现为
 * 「查不到可用的有效购物车」，由 {@link AgentCartService} 统一映射为 {@code 404 CART_NOT_FOUND}。
 */
public interface AgentCartRepository extends JpaRepository<AgentCart, String> {
}
