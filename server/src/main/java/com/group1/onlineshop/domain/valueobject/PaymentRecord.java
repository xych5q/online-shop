package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 支付记录值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-P4、FR-P5，DDD 约定第 7 章）。
 *
 * <p>只记录渠道类型、支付流水号、支付时间与金额，不存卡号，支付为模拟不接真实资金渠道（FR-P5）；
 * 退款原路退回，取消与退款记录前后一致、金额可核对（FR-P4）。不可变、构造时校验、无副作用。
 */
public final class PaymentRecord {

    private final PaymentMethod method;
    private final String serialNo;
    private final LocalDateTime paidAt;
    private final Money amount;

    public PaymentRecord(PaymentMethod method, String serialNo, LocalDateTime paidAt, Money amount) {
        if (method == null) {
            throw new DomainException("支付渠道不能为空");
        }
        if (serialNo == null || serialNo.isBlank()) {
            throw new DomainException("支付流水号不能为空");
        }
        if (paidAt == null) {
            throw new DomainException("支付时间不能为空");
        }
        if (amount == null) {
            throw new DomainException("支付金额不能为空");
        }
        this.method = method;
        this.serialNo = serialNo.trim();
        this.paidAt = paidAt;
        this.amount = amount;
    }

    public PaymentMethod method() { return method; }
    public String serialNo() { return serialNo; }
    public LocalDateTime paidAt() { return paidAt; }
    public Money amount() { return amount; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PaymentRecord that)) return false;
        return method == that.method && serialNo.equals(that.serialNo)
                && paidAt.equals(that.paidAt) && amount.equals(that.amount);
    }

    @Override
    public int hashCode() { return Objects.hash(method, serialNo, paidAt, amount); }
}
