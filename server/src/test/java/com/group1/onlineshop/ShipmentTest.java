package com.group1.onlineshop;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.aggregate.Shipment;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.ShipmentStatus;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L4-1 Shipment 聚合单元测试（纯 Java，不依赖 Spring / 数据库）。
 *
 * <p>覆盖：初始已揽收、四态单向推进、跳级/回退/末端拒绝、运单号只能改一次、
 * 轨迹追加、事件 pull 后清空。
 */
class ShipmentTest {

    private Shipment newShipment() {
        return Shipment.create(100L, Carrier.SF, new TrackingNo("SF1234567890"), "admin");
    }

    /** 用例 1：发货创建即「已揽收」，写一条轨迹，暂不产生状态变更事件。 */
    @Test
    void 创建即已揽收并写首条轨迹() {
        Shipment shipment = newShipment();

        assertEquals(100L, shipment.orderId());
        assertEquals(Carrier.SF, shipment.carrier());
        assertEquals("SF1234567890", shipment.trackingNo().value());
        assertEquals(ShipmentStatus.PICKED, shipment.status());
        assertEquals(1, shipment.traces().size());
        assertEquals(ShipmentStatus.PICKED, shipment.traces().get(0).status());
        assertEquals("admin", shipment.traces().get(0).operator());
        assertTrue(shipment.pullEvents().isEmpty(), "创建不是状态变更，不产生事件");
    }

    /** 用例 2：四态按顺序推进，每次追加轨迹并产生事件。 */
    @Test
    void 四态单向推进() {
        Shipment shipment = newShipment();

        shipment.advanceTo(ShipmentStatus.IN_TRANSIT, "admin");
        shipment.advanceTo(ShipmentStatus.OUT_FOR_DELIVERY, "admin");
        shipment.advanceTo(ShipmentStatus.DELIVERED, "admin");

        assertEquals(ShipmentStatus.DELIVERED, shipment.status());
        assertEquals(4, shipment.traces().size());
        assertEquals(3, shipment.pullEvents().size());
        assertEquals(ShipmentStatus.DELIVERED, shipment.traces().get(3).status());
    }

    /** 用例 3：跳级被拒。 */
    @Test
    void 跳级被拒() {
        Shipment shipment = newShipment();
        DomainException ex = assertThrows(DomainException.class,
                () -> shipment.advanceTo(ShipmentStatus.OUT_FOR_DELIVERY, "admin"));
        assertEquals("物流状态只能单向推进一级：已揽收 → 派送中", ex.getMessage());
        assertEquals(ShipmentStatus.PICKED, shipment.status());
        assertTrue(shipment.pullEvents().isEmpty());
    }

    /** 用例 4：回退被拒。 */
    @Test
    void 回退被拒() {
        Shipment shipment = newShipment();
        shipment.advanceTo(ShipmentStatus.IN_TRANSIT, "admin");
        assertThrows(DomainException.class,
                () -> shipment.advanceTo(ShipmentStatus.PICKED, "admin"));
        assertEquals(ShipmentStatus.IN_TRANSIT, shipment.status());
    }

    /** 用例 5：已签收是末态，不能再推进。 */
    @Test
    void 末端不能再推进() {
        Shipment shipment = newShipment();
        shipment.advanceTo(ShipmentStatus.IN_TRANSIT, "admin");
        shipment.advanceTo(ShipmentStatus.OUT_FOR_DELIVERY, "admin");
        shipment.advanceTo(ShipmentStatus.DELIVERED, "admin");
        assertThrows(DomainException.class,
                () -> shipment.advanceTo(ShipmentStatus.DELIVERED, "admin"));
    }

    /** 用例 6：运单号第一次可改，第二次抛异常。 */
    @Test
    void 运单号只能修改一次() {
        Shipment shipment = newShipment();
        shipment.modifyTrackingNo(new TrackingNo("SF9999999999"));
        assertEquals("SF9999999999", shipment.trackingNo().value());
        assertTrue(shipment.trackingNoModified());

        DomainException ex = assertThrows(DomainException.class,
                () -> shipment.modifyTrackingNo(new TrackingNo("SF0000000000")));
        assertEquals("运单号只能修改一次", ex.getMessage());
        assertEquals("SF9999999999", shipment.trackingNo().value());
    }

    /** 用例 7：pullEvents 取出后清空，避免重复派发。 */
    @Test
    void pullEvents取出后清空() {
        Shipment shipment = newShipment();
        shipment.advanceTo(ShipmentStatus.IN_TRANSIT, "admin");
        assertEquals(1, shipment.pullEvents().size());
        assertTrue(shipment.pullEvents().isEmpty());
    }
}
