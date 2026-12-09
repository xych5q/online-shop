package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 售后有效期值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-A1、FR-X3，DDD 约定第 7 章）。
 *
 * <p>交易完成后 14 天内可申请售后，金卡会员延长至 30 天（FR-A1、FR-X3）。
 * 由 MemberLevel 取值构造，不可变、无副作用；超期判定为纯函数，前端据此拦截（C15）。
 */
public final class AfterSaleWindow {

    private final LocalDateTime completedAt;
    private final int days;

    public AfterSaleWindow(LocalDateTime completedAt, MemberLevel memberLevel) {
        if (completedAt == null) {
            throw new DomainException("交易完成时间不能为空");
        }
        if (memberLevel == null) {
            throw new DomainException("会员等级不能为空");
        }
        this.completedAt = completedAt;
        this.days = memberLevel.afterSaleDays();
    }

    public LocalDateTime completedAt() { return completedAt; }
    public int days() { return days; }

    /** 售后申请截止时间 */
    public LocalDateTime deadline() {
        return completedAt.plusDays(days);
    }

    /** 给定时刻是否仍在售后有效期内 */
    public boolean covers(LocalDateTime applyAt) {
        if (applyAt == null) {
            throw new DomainException("申请时间不能为空");
        }
        return !applyAt.isBefore(completedAt) && !applyAt.isAfter(deadline());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AfterSaleWindow that)) return false;
        return days == that.days && completedAt.equals(that.completedAt);
    }

    @Override
    public int hashCode() { return Objects.hash(completedAt, days); }
}
