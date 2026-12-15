package com.group1.onlineshop.domain.aggregate;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.event.ShipmentStatusChangedEvent;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.ShipmentStatus;
import com.group1.onlineshop.domain.valueobject.TrackingNo;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 配送聚合根（迭代 4 · L4-1，SRS FR-L1~L4）。
 *
 * <p>一单一发货：{@code orderId} 唯一；聚合靠业务方法流转、不暴露 setter，
 * 非法流转抛 {@link DomainException}（C4-2 DDD 约定）。
 *
 * <p>物流四态严格单向：
 * <pre>
 * 已揽收 PICKED → 运输中 IN_TRANSIT → 派送中 OUT_FOR_DELIVERY → 已签收 DELIVERED
 * </pre>
 *
 * <p>运单号由卖家发货时录入，<b>只能修改一次</b>；每次状态推进追加一条轨迹并产生
 * {@link ShipmentStatusChangedEvent}，由应用服务保存后 {@link #pullEvents()} 取出，
 * 交独立事务处理（SRS §7，不依赖 Spring Event）。
 */
public class Shipment {

    private final Long orderId;
    private Long id;
    private Carrier carrier;
    private TrackingNo trackingNo;
    private boolean trackingNoModified;
    private ShipmentStatus status;
    private final LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private final List<ShipmentTrace> traces = new ArrayList<>();
    private final List<ShipmentStatusChangedEvent> events = new ArrayList<>();

    private Shipment(Long id, Long orderId, Carrier carrier, TrackingNo trackingNo,
                     boolean trackingNoModified, ShipmentStatus status,
                     LocalDateTime createdAt, LocalDateTime updatedAt,
                     List<ShipmentTrace> traces) {
        this.id = id;
        this.orderId = orderId;
        this.carrier = carrier;
        this.trackingNo = trackingNo;
        this.trackingNoModified = trackingNoModified;
        this.status = status;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.traces.addAll(traces);
    }

    /**
     * 发货创建配送单：初始状态「已揽收」，写第一条轨迹。
     *
     * @throws DomainException orderId / carrier / trackingNo 为空
     */
    public static Shipment create(Long orderId, Carrier carrier, TrackingNo trackingNo, String operator) {
        if (orderId == null) {
            throw new DomainException("订单不能为空");
        }
        if (carrier == null) {
            throw new DomainException("快递公司不能为空");
        }
        if (trackingNo == null) {
            throw new DomainException("运单号不能为空");
        }
        LocalDateTime now = LocalDateTime.now();
        Shipment shipment = new Shipment(null, orderId, carrier, trackingNo, false,
                ShipmentStatus.PICKED, now, now, List.of());
        shipment.traces.add(new ShipmentTrace(ShipmentStatus.PICKED, ShipmentStatus.PICKED.label(), now, operator));
        return shipment;
    }

    /** 仓储重建聚合（infrastructure 使用；不产生新轨迹/事件）。 */
    public static Shipment reconstitute(Long id, Long orderId, Carrier carrier, TrackingNo trackingNo,
                                        boolean trackingNoModified, ShipmentStatus status,
                                        LocalDateTime createdAt, LocalDateTime updatedAt,
                                        List<ShipmentTrace> traces) {
        return new Shipment(id, orderId, carrier, trackingNo, trackingNoModified, status,
                createdAt, updatedAt, traces);
    }

    /**
     * 修改运单号：只允许修改一次，第二次抛领域异常。
     *
     * @throws DomainException 运单号为空 / 已修改过
     */
    public void modifyTrackingNo(TrackingNo newNo) {
        if (newNo == null) {
            throw new DomainException("运单号不能为空");
        }
        if (trackingNoModified) {
            throw new DomainException("运单号只能修改一次");
        }
        this.trackingNo = newNo;
        this.trackingNoModified = true;
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * 推进物流状态：只能推进到下一状态，跳级/回退/末端再推进均抛领域异常。
     *
     * @throws DomainException 非法目标状态
     */
    public void advanceTo(ShipmentStatus target, String operator) {
        if (target == null) {
            throw new DomainException("目标物流状态不能为空");
        }
        if (!status.canAdvanceTo(target)) {
            throw new DomainException("物流状态只能单向推进一级：" + status.label() + " → " + target.label());
        }
        ShipmentStatus from = status;
        LocalDateTime now = LocalDateTime.now();
        this.status = target;
        this.updatedAt = now;
        this.traces.add(new ShipmentTrace(target, target.label(), now, operator));
        this.events.add(new ShipmentStatusChangedEvent(id, orderId, from, target, operator, now));
    }

    /** 取出并清空聚合内待发布事件（SRS §7：聚合 pull，不依赖 Spring Event）。 */
    public List<ShipmentStatusChangedEvent> pullEvents() {
        List<ShipmentStatusChangedEvent> pending = List.copyOf(events);
        events.clear();
        return pending;
    }

    public Long id() {
        return id;
    }

    public Long orderId() {
        return orderId;
    }

    public Carrier carrier() {
        return carrier;
    }

    public TrackingNo trackingNo() {
        return trackingNo;
    }

    public boolean trackingNoModified() {
        return trackingNoModified;
    }

    public ShipmentStatus status() {
        return status;
    }

    public LocalDateTime createdAt() {
        return createdAt;
    }

    public LocalDateTime updatedAt() {
        return updatedAt;
    }

    /** 只读轨迹，按发生顺序排列。 */
    public List<ShipmentTrace> traces() {
        return Collections.unmodifiableList(traces);
    }
}
