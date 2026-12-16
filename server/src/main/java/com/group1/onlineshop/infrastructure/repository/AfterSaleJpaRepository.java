package com.group1.onlineshop.infrastructure.repository;

import com.group1.onlineshop.infrastructure.persistence.AfterSalePO;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 售后 Spring Data 仓储（infrastructure 内部使用）。 */
public interface AfterSaleJpaRepository extends JpaRepository<AfterSalePO, Long> {

    List<AfterSalePO> findByBuyerIdOrderByCreatedAtDescIdDesc(Long buyerId);

    List<AfterSalePO> findAllByOrderByCreatedAtDescIdDesc();

    List<AfterSalePO> findByOrderItemIdOrderByCreatedAtDescIdDesc(Long orderItemId);

    List<AfterSalePO> findByStatusOrderByCreatedAtDescIdDesc(String status);

    boolean existsByAfterSaleNo(String afterSaleNo);
}
