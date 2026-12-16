package com.group1.onlineshop.infrastructure.repository;

import com.group1.onlineshop.domain.aggregate.Shipment;
import com.group1.onlineshop.domain.aggregate.ShipmentTrace;
import com.group1.onlineshop.domain.repository.ShipmentRepository;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.ShipmentStatus;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import com.group1.onlineshop.infrastructure.persistence.ShipmentPO;
import com.group1.onlineshop.infrastructure.persistence.ShipmentTracePO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 配送仓储实现（迭代 4 · L4-1；SRS §7：接口在 domain、实现在 infrastructure）。
 *
 * <p>负责 PO 与 {@link Shipment} 聚合的双向映射；domain 层不依赖 JPA。
 */
@Repository
@RequiredArgsConstructor
public class ShipmentRepositoryAdapter implements ShipmentRepository {

    private final ShipmentJpaRepository shipmentJpaRepository;
    private final ShipmentTraceJpaRepository shipmentTraceJpaRepository;

    @Override
    public Optional<Shipment> findById(Long id) {
        return shipmentJpaRepository.findById(id).map(this::toDomain);
    }

    @Override
    public Optional<Shipment> findByOrderId(Long orderId) {
        return shipmentJpaRepository.findByOrderId(orderId).map(this::toDomain);
    }

    @Override
    public List<Shipment> findAll() {
        return shipmentJpaRepository.findAll().stream().map(this::toDomain).toList();
    }

    @Override
    @Transactional
    public Shipment save(Shipment shipment) {
        ShipmentPO po = shipment.id() == null
                ? new ShipmentPO()
                : shipmentJpaRepository.findById(shipment.id()).orElseGet(ShipmentPO::new);
        po.setOrderId(shipment.orderId());
        po.setCarrier(shipment.carrier().name());
        po.setTrackingNo(shipment.trackingNo().value());
        po.setTrackingNoModified(shipment.trackingNoModified());
        po.setStatus(shipment.status().name());
        po.setCreatedAt(shipment.createdAt());
        po.setUpdatedAt(shipment.updatedAt());
        ShipmentPO saved = shipmentJpaRepository.saveAndFlush(po);

        // 轨迹整体重写（单笔配送轨迹量小，避免逐条比对）
        shipmentTraceJpaRepository.deleteByShipmentId(saved.getId());
        List<ShipmentTracePO> tracePOs = shipment.traces().stream().map(trace -> {
            ShipmentTracePO tracePO = new ShipmentTracePO();
            tracePO.setShipmentId(saved.getId());
            tracePO.setStatus(trace.status().name());
            tracePO.setOperator(trace.operator());
            tracePO.setChangedAt(trace.changedAt());
            return tracePO;
        }).toList();
        shipmentTraceJpaRepository.saveAll(tracePOs);

        return toDomain(saved);
    }

    private Shipment toDomain(ShipmentPO po) {
        List<ShipmentTrace> traces = shipmentTraceJpaRepository
                .findByShipmentIdOrderByChangedAtAscIdAsc(po.getId()).stream()
                .map(trace -> new ShipmentTrace(
                        ShipmentStatus.valueOf(trace.getStatus()),
                        ShipmentStatus.valueOf(trace.getStatus()).label(),
                        trace.getChangedAt(),
                        trace.getOperator()))
                .toList();
        return Shipment.reconstitute(
                po.getId(),
                po.getOrderId(),
                Carrier.valueOf(po.getCarrier()),
                new TrackingNo(po.getTrackingNo()),
                po.isTrackingNoModified(),
                ShipmentStatus.valueOf(po.getStatus()),
                po.getCreatedAt(),
                po.getUpdatedAt(),
                traces);
    }
}
