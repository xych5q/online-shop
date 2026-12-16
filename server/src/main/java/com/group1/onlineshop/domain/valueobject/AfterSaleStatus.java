package com.group1.onlineshop.domain.valueobject;

/**
 * 售后申请状态（迭代 4 · D4-2；SRS FR-A3）。
 *
 * <p>三态：待处理 PENDING → 已完成 COMPLETED / 已驳回 REJECTED。
 * 「受理登记」是商家在处理中的操作，不单独增加状态。
 */
public enum AfterSaleStatus {
    PENDING("待处理"),
    COMPLETED("已完成"),
    REJECTED("已驳回");

    private final String label;

    AfterSaleStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean isFinal() {
        return this != PENDING;
    }
}
