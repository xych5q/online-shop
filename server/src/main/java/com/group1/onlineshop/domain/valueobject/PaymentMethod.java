package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

/**
 * 支付渠道枚举（迭代 4 · C4-2 DDD 骨架；SRS FR-P2、FR-P5，DDD 约定第 7 章）。
 *
 * <p>三种渠道：银行卡与信用卡、支付宝、微信（FR-P2）。支付成功前可换渠道，成功后固定，
 * 渠道选择只影响支付页、不改变订单状态流转。只记录渠道类型，不存卡号（FR-P5）。
 */
public enum PaymentMethod {

    BANK_CARD("银行卡与信用卡"),
    ALIPAY("支付宝"),
    WECHAT("微信");

    private final String label;

    PaymentMethod(String label) {
        this.label = label;
    }

    public String label() { return label; }

    public static PaymentMethod fromLabel(String label) {
        if (label == null) {
            throw new DomainException("支付渠道不能为空");
        }
        for (PaymentMethod m : values()) {
            if (m.label.equals(label.trim()) || m.name().equalsIgnoreCase(label.trim())) {
                return m;
            }
        }
        throw new DomainException("不支持的支付渠道：" + label + "，仅支持银行卡与信用卡、支付宝、微信");
    }
}
