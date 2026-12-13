package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

/**
 * 快递公司枚举（迭代 4 · C4-2 DDD 骨架；SRS FR-L3，DDD 约定第 7 章）。
 *
 * <p>固定列举顺丰、中通、圆通三家，不支持自定义添加；卖家发货时选定（FR-L3）。
 * 不可变、无副作用。
 */
public enum Carrier {

    SF("顺丰"),
    ZHONGTO("中通"),
    YUANTO("圆通");

    private final String label;

    Carrier(String label) {
        this.label = label;
    }

    public String label() { return label; }

    /** 按前端传入名称解析，未知值抛领域异常（不允许自定义快递） */
    public static Carrier fromLabel(String label) {
        if (label == null) {
            throw new DomainException("快递公司不能为空");
        }
        for (Carrier c : values()) {
            if (c.label.equals(label.trim()) || c.name().equalsIgnoreCase(label.trim())) {
                return c;
            }
        }
        throw new DomainException("不支持的快递公司：" + label + "，仅支持顺丰、中通、圆通");
    }
}
