package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.math.BigDecimal;

/**
 * 会员等级值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-X2、FR-X3，DDD 约定第 7 章）。
 *
 * <p>按累计消费分普通、银卡、金卡，下单分别原价、95 折、9 折，折扣只作用于商品金额（FR-X2）；
 * 售后无忧期金卡由 14 天延长至 30 天（FR-X3）。不可变、构造时校验、无副作用。
 */
public final class MemberLevel {

    public enum Level {
        REGULAR("普通", new BigDecimal("1.00"), 14),
        SILVER("银卡", new BigDecimal("0.95"), 14),
        GOLD("金卡", new BigDecimal("0.90"), 30);

        private final String label;
        private final BigDecimal discount;
        private final int afterSaleDays;

        Level(String label, BigDecimal discount, int afterSaleDays) {
            this.label = label;
            this.discount = discount;
            this.afterSaleDays = afterSaleDays;
        }

        public String label() { return label; }
        public BigDecimal discount() { return discount; }
        public int afterSaleDays() { return afterSaleDays; }
    }

    private final Level level;

    public MemberLevel(Level level) {
        if (level == null) {
            throw new DomainException("会员等级不能为空");
        }
        this.level = level;
    }

    /** 按累计消费金额判定等级（门槛为本组自定参数，FR-X2） */
    public static MemberLevel fromTotalSpent(Money totalSpent) {
        if (totalSpent == null) {
            throw new DomainException("累计消费金额不能为空");
        }
        BigDecimal v = totalSpent.amount();
        if (v.compareTo(new BigDecimal("5000")) >= 0) return new MemberLevel(Level.GOLD);
        if (v.compareTo(new BigDecimal("1000")) >= 0) return new MemberLevel(Level.SILVER);
        return new MemberLevel(Level.REGULAR);
    }

    public MemberLevel.Level level() { return level; }

    /** 商品金额折扣率 */
    public BigDecimal discount() { return level.discount(); }

    /** 售后申请期天数 */
    public int afterSaleDays() { return level.afterSaleDays(); }

    @Override
    public String toString() { return level.label(); }
}
