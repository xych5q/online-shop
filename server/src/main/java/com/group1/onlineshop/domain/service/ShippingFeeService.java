package com.group1.onlineshop.domain.service;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.valueobject.Money;

/**
 * 运费领域服务（迭代 4 · L4-4，SRS FR-X1）。
 *
 * <p>规则：单笔订单商品金额满门槛免配送费，未满收固定运费；门槛与金额由配置注入，
 * 默认 100 元 / 8 元（SRS FR-X1，组内可配）。运费由买家承担并计入订单总额，不参与折扣。
 */
public class ShippingFeeService {

    private final Money freeThreshold;
    private final Money fee;

    public ShippingFeeService(Money freeThreshold, Money fee) {
        if (freeThreshold == null || fee == null) {
            throw new DomainException("运费配置不能为空");
        }
        this.freeThreshold = freeThreshold;
        this.fee = fee;
    }

    /**
     * 按商品金额计算运费：金额 ≥ 门槛免运费，否则收固定运费。
     *
     * @param goodsAmount 商品金额（折扣前）
     */
    public Money feeFor(Money goodsAmount) {
        if (goodsAmount == null) {
            throw new DomainException("商品金额不能为空");
        }
        return goodsAmount.greaterThanOrEqual(freeThreshold) ? Money.ZERO : fee;
    }

    public Money freeThreshold() {
        return freeThreshold;
    }

    public Money fee() {
        return fee;
    }
}
