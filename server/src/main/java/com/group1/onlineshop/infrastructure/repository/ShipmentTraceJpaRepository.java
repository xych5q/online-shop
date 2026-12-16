package com.group1.onlineshop.infrastructure.repository;

import com.group1.onlineshop.infrastructure.persistence.ShipmentTracePO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 物流轨迹 Spring Data 仓储（infrastructure 内部使用）。 */
public interface ShipmentTraceJpaRepository extends JpaRepository<ShipmentTracePO, Long> {

    List<ShipmentTracePO> findByShipmentIdOrderByChangedAtAscIdAsc(Long shipmentId);

    void deleteByShipmentId(Long shipmentId);
}
