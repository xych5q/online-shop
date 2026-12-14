package com.group1.onlineshop.domain.service;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.valueobject.Money;

/**
 * 新客首单立减领域服务（迭代 4 · L4-4，SRS FR-X5）。
 *
 * <p>规则：首次下单立减固定金额（默认 10 元），仅首单生效；可与会员/生日优惠同享。
 * 减免额不超过折后商品金额，避免应付为负。
 */
public class FirstOrderDiscount {

    private final Money amount;

    public FirstOrderDiscount(Money amount) {
        if (amount == null) {
            throw new DomainException("首单立减金额不能为空");
        }
        this.amount = amount;
    }

    /** 首单返回固定立减额，非首单返回 0 */
    public Money discountFor(boolean firstOrder) {
        return firstOrder ? amount : Money.ZERO;
    }

    public Money amount() {
        return amount;
    }
}
