package com.group1.onlineshop.infrastructure.repository;

import com.group1.onlineshop.infrastructure.persistence.ShipmentPO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 配送单 Spring Data 仓储（infrastructure 内部使用）。 */
public interface ShipmentJpaRepository extends JpaRepository<ShipmentPO, Long> {

    Optional<ShipmentPO> findByOrderId(Long orderId);
}
