package com.group1.onlineshop.repository;

import com.group1.onlineshop.entity.CheckoutSessionItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 结算会话明细仓储（迭代 5 · Agent+ 阶段 3，王振涛 W5-1）。 */
public interface CheckoutSessionItemRepository extends JpaRepository<CheckoutSessionItem, Long> {

    /** 取某会话的全部明细（写入顺序即 line_items 顺序） */
    List<CheckoutSessionItem> findAllBySessionIdOrderByIdAsc(String sessionId);
}
