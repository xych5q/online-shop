package com.group1.onlineshop.domain.valueobject;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 售后退款金额值对象（SRS FR-A4 / C.3.4-4）。
 *
 * <p>口径：退款金额等于该订单项实付金额，不含运费。当前 OrderItem 尚无价格快照，
 * 订单实付商品额 = 订单实付总额 − 运费；订单项商品额按商品当前价 × 数量计算
 * （FR-C11 商品发布后价格不可修改），再按商品额占比分摊订单实付商品额。
 * 单件订单即为「订单实付总额 − 运费」。
 */
public final class RefundAmount {

    private final Money amount;

    private RefundAmount(Money amount) {
        this.amount = amount;
    }

    public static RefundAmount forItem(Money itemGoodsAmount, Money goodsTotal, Money orderPaidGoods) {
        if (itemGoodsAmount == null || goodsTotal == null || orderPaidGoods == null) {
            return new RefundAmount(new Money(BigDecimal.ZERO));
        }
        BigDecimal totalGoods = goodsTotal.amount();
        BigDecimal paidGoods = orderPaidGoods.amount();
        if (paidGoods.signum() < 0) {
            paidGoods = BigDecimal.ZERO;
        }
        if (totalGoods.signum() <= 0 || itemGoodsAmount.amount().signum() <= 0) {
            return new RefundAmount(new Money(BigDecimal.ZERO));
        }
        BigDecimal value = paidGoods.multiply(itemGoodsAmount.amount())
                .divide(totalGoods, 2, RoundingMode.HALF_UP);
        if (value.compareTo(paidGoods) > 0) {
            value = paidGoods;
        }
        return new RefundAmount(new Money(value));
    }

    public Money amount() {
        return amount;
    }
}
