package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.util.Objects;

/**
 * 运单号值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-L3，DDD 约定第 7 章）。
 *
 * <p>卖家发货时手动录入，预留对接端口但本期不接（FR-L3）。不可变、构造校验非空、无副作用。
 */
public final class TrackingNo {

    private final String value;

    public TrackingNo(String value) {
        if (value == null || value.isBlank()) {
            throw new DomainException("运单号不能为空");
        }
        this.value = value.trim();
    }

    public String value() { return value; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TrackingNo that)) return false;
        return value.equals(that.value);
    }

    @Override
    public int hashCode() { return Objects.hash(value); }

    @Override
    public String toString() { return value; }
}
