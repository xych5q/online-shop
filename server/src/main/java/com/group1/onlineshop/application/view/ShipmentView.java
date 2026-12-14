package com.group1.onlineshop.application.view;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.aggregate.Shipment;
import com.group1.onlineshop.domain.aggregate.ShipmentTrace;
import com.group1.onlineshop.domain.valueobject.ShipmentStatus;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 物流查询只读视图（迭代 4 · L4-1/L4-2）。
 *
 * <p>买家与商家共用：未发货时 {@code shipped=false}、状态「待发货」；
 * 已发货返回快递公司、运单号、四态、轨迹、是否还能改运单号、下一状态。
 */
public record ShipmentView(
        boolean shipped,
        Long orderId,
        String orderNo,
        String carrier,
        String carrierLabel,
        String trackingNo,
        String status,
        String statusLabel,
        boolean canModifyTrackingNo,
        String nextStatus,
        String nextStatusLabel,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        List<Trace> traces) {

    /** 轨迹只读项 */
    public record Trace(String status, String statusLabel, LocalDateTime changedAt, String operator) {
    }

    /** 未发货视图（FR-L5：显示待发货、不显示轨迹） */
    public static ShipmentView unshipped(Long orderId, String orderNo) {
        return new ShipmentView(false, orderId, orderNo, null, null, null,
                "PENDING_SHIPMENT", "待发货", false, null, null,
                null, null, List.of());
    }

    /** 已发货视图 */
    public static ShipmentView of(Shipment shipment, String orderNo) {
        ShipmentStatus next = nextOrNull(shipment.status());
        List<Trace> traceViews = shipment.traces().stream()
                .map(trace -> new Trace(trace.status().name(), trace.label(), trace.changedAt(), trace.operator()))
                .toList();
        return new ShipmentView(true, shipment.orderId(), orderNo,
                shipment.carrier().name(), shipment.carrier().label(),
                shipment.trackingNo().value(),
                shipment.status().name(), shipment.status().label(),
                !shipment.trackingNoModified(),
                next == null ? null : next.name(),
                next == null ? null : next.label(),
                shipment.createdAt(), shipment.updatedAt(), traceViews);
    }

    private static ShipmentStatus nextOrNull(ShipmentStatus status) {
        try {
            return status.next();
        } catch (DomainException e) {
            return null; // 已签收为末态
        }
    }

    /** 转为接口返回结构 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("shipped", shipped);
        map.put("orderId", orderId);
        map.put("orderNo", orderNo);
        map.put("carrier", carrier);
        map.put("carrierLabel", carrierLabel);
        map.put("trackingNo", trackingNo);
        map.put("status", status);
        map.put("statusLabel", statusLabel);
        map.put("canModifyTrackingNo", canModifyTrackingNo);
        map.put("nextStatus", nextStatus);
        map.put("nextStatusLabel", nextStatusLabel);
        map.put("createdAt", createdAt);
        map.put("updatedAt", updatedAt);
        map.put("traces", traces.stream().map(trace -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("status", trace.status());
            item.put("statusLabel", trace.statusLabel());
            item.put("changedAt", trace.changedAt());
            item.put("operator", trace.operator());
            return item;
        }).toList());
        return map;
    }
}
