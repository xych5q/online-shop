package com.group1.onlineshop.domain.repository;

import com.group1.onlineshop.domain.aggregate.Shipment;

import java.util.Optional;

/**
 * 配送仓储接口（迭代 4 · L4-1；C4-2 约定：接口在 domain、实现在 infrastructure）。
 */
public interface ShipmentRepository extends DomainRepository<Shipment, Long> {

    /** 按订单查配送单（一单一发货，orderId 唯一） */
    Optional<Shipment> findByOrderId(Long orderId);
}
