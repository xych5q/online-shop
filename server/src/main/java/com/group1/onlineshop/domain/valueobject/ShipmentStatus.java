package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

/**
 * 物流状态值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-L4，DDD 约定第 7 章）。
 *
 * <p>已揽收、运输中、派送中、已签收四态，由卖家在后台更新，严格单向不回退，状态变更与轨迹保留（FR-L4）。
 * 用序号表达单向推进：只能前进到相邻的下一态，重复推进或回退抛领域异常。
 */
public enum ShipmentStatus {

    PICKED(1, "已揽收"),
    IN_TRANSIT(2, "运输中"),
    OUT_FOR_DELIVERY(3, "派送中"),
    DELIVERED(4, "已签收");

    private final int step;
    private final String label;

    ShipmentStatus(int step, String label) {
        this.step = step;
        this.label = label;
    }

    public int step() { return step; }
    public String label() { return label; }

    /** 推进到下一物流状态，已签收为末态不可再推进 */
    public ShipmentStatus next() {
        for (ShipmentStatus s : values()) {
            if (s.step == this.step + 1) {
                return s;
            }
        }
        throw new DomainException("物流状态已是末态（" + label + "），不能再推进");
    }

    /** 校验目标状态是否为合法的后继（严格单向、只能前进一格） */
    public boolean canAdvanceTo(ShipmentStatus target) {
        return target != null && target.step == this.step + 1;
    }
}
