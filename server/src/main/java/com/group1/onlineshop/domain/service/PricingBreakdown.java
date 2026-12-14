package com.group1.onlineshop.domain.service;

import com.group1.onlineshop.domain.valueobject.Money;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 订单价格明细（迭代 4 · L4-4，SRS FR-X1~X5；US-34 结算页逐项展示）。
 *
 * <p>会员折扣与生日礼遇不叠加，只有实际生效的一项非零（{@code discountSource} 标明来源）；
 * 运费按商品金额计算，不参与折扣；首单立减可与上述优惠同享。
 */
public record PricingBreakdown(
        Money goodsAmount,
        Money memberDiscount,
        Money birthdayDiscount,
        Money firstOrderDiscount,
        Money shippingFee,
        Money totalDiscount,
        Money payable,
        boolean freeShipping,
        String discountSource) {

    /** 转接口/前端展示结构（金额统一输出两位小数 BigDecimal） */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("goodsAmount", goodsAmount.amount());
        map.put("memberDiscount", memberDiscount.amount());
        map.put("birthdayDiscount", birthdayDiscount.amount());
        map.put("firstOrderDiscount", firstOrderDiscount.amount());
        map.put("shippingFee", shippingFee.amount());
        map.put("totalDiscount", totalDiscount.amount());
        map.put("payable", payable.amount());
        map.put("freeShipping", freeShipping);
        map.put("discountSource", discountSource);
        return map;
    }
}
