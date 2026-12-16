package com.group1.onlineshop.domain.repository;

import com.group1.onlineshop.domain.aggregate.AfterSale;
import com.group1.onlineshop.domain.valueobject.AfterSaleStatus;

import java.util.List;

/**
 * 售后仓储接口（C4-2 约定：接口在 domain、实现在 infrastructure）。
 */
public interface AfterSaleRepository extends DomainRepository<AfterSale, Long> {

    List<AfterSale> findByBuyerIdOrderByCreatedAtDesc(Long buyerId);

    List<AfterSale> findAllOrderByCreatedAtDesc();

    List<AfterSale> findByOrderItemId(Long orderItemId);

    List<AfterSale> findByStatusOrderByCreatedAtDesc(AfterSaleStatus status);

    boolean existsByAfterSaleNo(String afterSaleNo);

    void delete(AfterSale afterSale);
}
