package com.group1.onlineshop.domain.port;

/**
 * 智能体订单买家身份端口（迭代 5 · Agent+ 阶段 3，D5-1 提供实现、W5-2 调用）。
 *
 * <p>按设计文档 §5.2：{@code buyer.phone} 是唯一身份锚，complete 时实际必填；
 * 手机号已注册 → 归属该账号，未注册 → 自动建号（用户名 = 手机号，随机初始密码，
 * 用户名撞号加后缀，电话唯一约束，T12）。本端口只返回归属的 {@code Buyer.id}，
 * 不进入商城登录态体系、不要求 SSO。
 *
 * <p>实现由董嘉润 D5-1 提供；事务归 W5-2 的 complete 方法（MANDATORY）。
 */
public interface AgentBuyerPort {

    /** 按手机号解析归属买家 id：已注册返回原账号，未注册自动建号后返回新账号 id。 */
    Long resolveOrCreateByPhone(String phone);
}
