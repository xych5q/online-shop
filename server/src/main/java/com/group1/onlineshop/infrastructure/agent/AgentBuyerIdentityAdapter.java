package com.group1.onlineshop.infrastructure.agent;

import com.group1.onlineshop.domain.port.AgentBuyerPort;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.service.BuyerIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 智能体买家身份端口适配器（迭代 5 · Agent+ 阶段 3，W5-2）。
 *
 * <p>衔接董嘉润 D5-1 的 {@link BuyerIdentityService#resolveOrCreateByPhone(String)}：
 * 手机号已注册归属原账号、未注册自动建号（T12）；事务归 W5-2 的 complete 方法。
 */
@Component
@RequiredArgsConstructor
public class AgentBuyerIdentityAdapter implements AgentBuyerPort {

    private final BuyerIdentityService buyerIdentityService;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long resolveOrCreateByPhone(String phone) {
        Buyer buyer = buyerIdentityService.resolveOrCreateByPhone(phone);
        return buyer.getId();
    }
}
