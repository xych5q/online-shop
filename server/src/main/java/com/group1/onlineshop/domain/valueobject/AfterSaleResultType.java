package com.group1.onlineshop.domain.valueobject;

/**
 * 商家录入的售后处理结果类型（FR-A4）。
 *
 * <p>退货、退款、换货三类，不存在「仅退款不退货」。
 */
public enum AfterSaleResultType {
    RETURN("退货"),
    REFUND("退款"),
    EXCHANGE("换货");

    private final String label;

    AfterSaleResultType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
