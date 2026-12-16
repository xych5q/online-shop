package com.group1.onlineshop;

import com.group1.onlineshop.domain.service.FirstOrderDiscount;
import com.group1.onlineshop.domain.service.OrderPricingService;
import com.group1.onlineshop.domain.service.PricingBreakdown;
import com.group1.onlineshop.domain.service.ShippingFeeService;
import com.group1.onlineshop.domain.valueobject.MemberLevel;
import com.group1.onlineshop.domain.valueobject.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L4-4 个性化定价领域服务单元测试（纯 Java，不依赖 Spring / 数据库）。
 *
 * <p>覆盖：满额包邮门槛、会员三档折扣、生日礼遇与会员折扣不叠加取更优惠、
 * 首单立减、运费不参与折扣、应付金额口径。
 */
class PricingServiceTest {

    private final ShippingFeeService shipping = new ShippingFeeService(Money.of("100"), Money.of("8"));
    private final FirstOrderDiscount firstOrder = new FirstOrderDiscount(Money.of("10"));
    private final OrderPricingService pricing = new OrderPricingService(shipping, firstOrder);

    private static final MemberLevel REGULAR = new MemberLevel(MemberLevel.Level.REGULAR);
    private static final MemberLevel SILVER = new MemberLevel(MemberLevel.Level.SILVER);
    private static final MemberLevel GOLD = new MemberLevel(MemberLevel.Level.GOLD);

    private void assertMoney(String expected, Money actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual.amount()),
                "期望 " + expected + "，实际 " + actual.amount());
    }

    /** 用例 1：满 100 免运费，未满收 8 元；门槛按折扣前商品金额。 */
    @Test
    void 满额包邮门槛() {
        assertMoney("8", shipping.feeFor(Money.of("99.99")));
        assertMoney("0", shipping.feeFor(Money.of("100")));
        assertMoney("0", shipping.feeFor(Money.of("100.01")));
    }

    /** 用例 2：普通会员、无生日、非首单——原价，满 100 免运费。 */
    @Test
    void 普通会员原价() {
        PricingBreakdown result = pricing.price(Money.of("200"), REGULAR, null, false);
        assertMoney("0", result.memberDiscount());
        assertMoney("0", result.birthdayDiscount());
        assertMoney("0", result.firstOrderDiscount());
        assertMoney("0", result.shippingFee());
        assertMoney("200", result.payable());
        assertEquals("NONE", result.discountSource());
    }

    /** 用例 3：银卡 95 折，只作用商品金额。 */
    @Test
    void 银卡九五折() {
        PricingBreakdown result = pricing.price(Money.of("200"), SILVER, null, false);
        assertMoney("10", result.memberDiscount());
        assertMoney("190", result.payable());
        assertEquals("MEMBER", result.discountSource());
    }

    /** 用例 4：金卡 9 折。 */
    @Test
    void 金卡九折() {
        PricingBreakdown result = pricing.price(Money.of("200"), GOLD, null, false);
        assertMoney("20", result.memberDiscount());
        assertMoney("180", result.payable());
    }

    /** 用例 5：普通会员生日当月额外 95 折。 */
    @Test
    void 普通会员生日礼遇() {
        PricingBreakdown result = pricing.price(Money.of("200"), REGULAR, YearMonth.now().getMonthValue(), false);
        assertMoney("0", result.memberDiscount());
        assertMoney("10", result.birthdayDiscount());
        assertMoney("190", result.payable());
        assertEquals("BIRTHDAY", result.discountSource());
    }

    /** 用例 6：金卡生日当月不叠加，取更优惠的会员 9 折，不再打 95 折。 */
    @Test
    void 金卡生日不叠加取会员折扣() {
        PricingBreakdown result = pricing.price(Money.of("200"), GOLD, YearMonth.now().getMonthValue(), false);
        assertMoney("20", result.memberDiscount());
        assertMoney("0", result.birthdayDiscount());
        assertMoney("180", result.payable());
        assertEquals("MEMBER", result.discountSource());
    }

    /** 用例 7：银卡与生日同为 95 折，只生效一档，不叠加。 */
    @Test
    void 银卡生日同档只生效一次() {
        PricingBreakdown result = pricing.price(Money.of("200"), SILVER, YearMonth.now().getMonthValue(), false);
        assertMoney("10", result.memberDiscount());
        assertMoney("0", result.birthdayDiscount());
        assertMoney("190", result.payable());
    }

    /** 用例 8：首单立减 10 元，可与会员优惠同享；运费另计。 */
    @Test
    void 首单立减可与优惠同享() {
        PricingBreakdown result = pricing.price(Money.of("50"), SILVER, null, true);
        assertMoney("2.50", result.memberDiscount());
        assertMoney("10", result.firstOrderDiscount());
        assertMoney("8", result.shippingFee());
        // 50 - 2.50 - 10 + 8 = 45.50
        assertMoney("45.50", result.payable());
        assertFalse(result.freeShipping());
    }

    /** 用例 9：首单立减不超过折后商品金额，避免应付为负。 */
    @Test
    void 首单立减不超过商品金额() {
        PricingBreakdown result = pricing.price(Money.of("5"), REGULAR, null, true);
        assertMoney("5", result.firstOrderDiscount());
        assertMoney("8", result.shippingFee());
        assertMoney("8", result.payable());
    }

    /** 用例 11：US-34 修正口径——577 元金卡生日首单：只取金卡 9 折，不再叠加生日 95 折，应付 509.30。 */
    @Test
    void 金卡生日首单按不叠加修正口径() {
        PricingBreakdown result = pricing.price(Money.of("577"), GOLD,
                YearMonth.now().getMonthValue(), true);
        assertMoney("57.70", result.memberDiscount());
        assertMoney("0", result.birthdayDiscount());
        assertMoney("10", result.firstOrderDiscount());
        assertMoney("0", result.shippingFee());
        // 577 - 57.70 - 10 = 509.30
        assertMoney("509.30", result.payable());
        assertEquals("MEMBER", result.discountSource());
    }

    /** 用例 12：生日月份不是当前月，不触发生日礼遇。 */
    @Test
    void 非生日当月不触发礼遇() {
        int otherMonth = YearMonth.now().getMonthValue() % 12 + 1;
        PricingBreakdown result = pricing.price(Money.of("200"), REGULAR, otherMonth, false);
        assertMoney("0", result.memberDiscount());
        assertMoney("0", result.birthdayDiscount());
        assertMoney("200", result.payable());
        assertEquals("NONE", result.discountSource());
    }

    /** 用例 10：非首单不立减；运费不参与折扣。 */
    @Test
    void 非首单不立减且运费不打折() {
        PricingBreakdown result = pricing.price(Money.of("80"), GOLD, null, false);
        assertMoney("8", result.memberDiscount());
        assertMoney("0", result.firstOrderDiscount());
        assertMoney("8", result.shippingFee());
        // 80 - 8 + 8 = 80
        assertMoney("80", result.payable());
        assertTrue(result.toMap().containsKey("shippingFee"));
    }
}
