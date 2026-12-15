package com.group1.onlineshop.domain.service;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.valueobject.MemberLevel;
import com.group1.onlineshop.domain.valueobject.Money;

import java.math.BigDecimal;
import java.time.YearMonth;

/**
 * 订单定价领域服务（迭代 4 · L4-4，SRS FR-X1~X5）。
 *
 * <p>规则：
 * <ul>
 *   <li>会员折扣：普通原价 / 银卡 95 折 / 金卡 9 折，只作用商品金额（FR-X2）</li>
 *   <li>生日礼遇：生日当月额外 95 折，与会员折扣<b>不叠加、取更优惠一档</b>（FR-X4）</li>
 *   <li>满额包邮：按商品金额（折扣前）计算运费，满 100 免、未满 8 元（FR-X1）</li>
 *   <li>新客首单：立减 10 元，可与上述优惠同享，减免不超过折后商品金额（FR-X5）</li>
 * </ul>
 *
 * <p>实付口径（SRS §4.4）：{@code payable = 商品金额 − 优惠金额 + 运费}，
 * 运费不参与折扣、不参与售后退款。
 */
public class OrderPricingService {

    /** 生日当月额外折扣率：5%（95 折） */
    private static final BigDecimal BIRTHDAY_RATE = new BigDecimal("0.05");

    private final ShippingFeeService shippingFeeService;
    private final FirstOrderDiscount firstOrderDiscount;

    public OrderPricingService(ShippingFeeService shippingFeeService, FirstOrderDiscount firstOrderDiscount) {
        if (shippingFeeService == null || firstOrderDiscount == null) {
            throw new DomainException("定价服务依赖不能为空");
        }
        this.shippingFeeService = shippingFeeService;
        this.firstOrderDiscount = firstOrderDiscount;
    }

    /**
     * 计算订单价格明细。
     *
     * @param goodsAmount   商品金额（折扣前）
     * @param memberLevel   会员等级；null 按普通会员
     * @param birthdayMonth 买家生日月份（1~12）；null 表示无生日；等于当前月份才触发生日礼遇
     * @param firstOrder    是否首单
     */
    public PricingBreakdown price(Money goodsAmount, MemberLevel memberLevel,
                                  Integer birthdayMonth, boolean firstOrder) {
        if (goodsAmount == null) {
            throw new DomainException("商品金额不能为空");
        }
        if (birthdayMonth != null && (birthdayMonth < 1 || birthdayMonth > 12)) {
            throw new DomainException("生日月份不合法：" + birthdayMonth);
        }
        MemberLevel level = memberLevel == null ? new MemberLevel(MemberLevel.Level.REGULAR) : memberLevel;

        Money member = goodsAmount.subtract(goodsAmount.multiply(level.discount()));
        boolean birthdayThisMonth = birthdayMonth != null && birthdayMonth == YearMonth.now().getMonthValue();
        Money birthday = birthdayThisMonth ? goodsAmount.multiply(BIRTHDAY_RATE) : Money.ZERO;

        // 不叠加：取更优惠的一档；相等时优先会员折扣
        Money effective;
        String source;
        if (!member.equals(Money.ZERO) && member.greaterThanOrEqual(birthday)) {
            effective = member;
            source = "MEMBER";
        } else if (!birthday.equals(Money.ZERO) && birthday.greaterThanOrEqual(member)) {
            effective = birthday;
            source = "BIRTHDAY";
        } else {
            effective = Money.ZERO;
            source = "NONE";
        }

        Money memberDiscount = "MEMBER".equals(source) ? member : Money.ZERO;
        Money birthdayDiscount = "BIRTHDAY".equals(source) ? birthday : Money.ZERO;

        Money afterDiscount = goodsAmount.subtract(effective);
        Money first = firstOrderDiscount.discountFor(firstOrder);
        // 首单立减不超过折后商品金额，避免应付为负
        if (first.greaterThanOrEqual(afterDiscount)) {
            first = afterDiscount;
        }

        Money shipping = shippingFeeService.feeFor(goodsAmount);
        Money totalDiscount = effective.add(first);
        Money payable = afterDiscount.subtract(first).add(shipping);

        return new PricingBreakdown(goodsAmount, memberDiscount, birthdayDiscount, first,
                shipping, totalDiscount, payable, shipping.equals(Money.ZERO), source);
    }
}
