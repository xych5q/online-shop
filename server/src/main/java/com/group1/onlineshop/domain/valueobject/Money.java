package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 金额值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-P、FR-X1、FR-X5，DDD 约定第 7 章）。
 *
 * <p>不可变、构造时校验、无副作用：金额不能为 null、不能为负，统一保留 2 位小数（四舍五入）。
 * 提供加、减、乘折扣等纯函数运算，均返回新的 Money，不修改自身。等额比较用 {@link #equals}。
 */
public final class Money {

    private static final int SCALE = 2;

    /** 零金额常量 */
    public static final Money ZERO = new Money(BigDecimal.ZERO);

    private final BigDecimal amount;

    public Money(BigDecimal amount) {
        if (amount == null) {
            throw new DomainException("金额不能为空");
        }
        if (amount.signum() < 0) {
            throw new DomainException("金额不能为负数：" + amount);
        }
        this.amount = amount.setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static Money of(String amount) {
        return new Money(new BigDecimal(amount));
    }

    public BigDecimal amount() {
        return amount;
    }

    /** 加上另一金额，返回新对象 */
    public Money add(Money other) {
        return new Money(this.amount.add(other.amount));
    }

    /** 减去另一金额，结果为负则抛领域异常（不允许出现负金额） */
    public Money subtract(Money other) {
        BigDecimal result = this.amount.subtract(other.amount);
        if (result.signum() < 0) {
            throw new DomainException("扣减后金额不能为负：" + result);
        }
        return new Money(result);
    }

    /** 按折扣率相乘（如 0.95 表示 95 折），返回新对象 */
    public Money multiply(BigDecimal rate) {
        if (rate == null || rate.signum() < 0) {
            throw new DomainException("折扣率不能为空或为负");
        }
        return new Money(this.amount.multiply(rate));
    }

    /** 是否达到指定门槛（满额包邮判定，FR-X1） */
    public boolean greaterThanOrEqual(Money threshold) {
        return this.amount.compareTo(threshold.amount) >= 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Money money)) return false;
        return amount.equals(money.amount);
    }

    @Override
    public int hashCode() {
        return Objects.hash(amount);
    }

    @Override
    public String toString() {
        return amount.toPlainString();
    }
}
