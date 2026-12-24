package com.group1.onlineshop.repository;

import com.group1.onlineshop.entity.CheckoutSession;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 结算会话仓储（迭代 5 · Agent+ 阶段 3，王振涛 W5-1/W5-2/W5-3）。 */
public interface CheckoutSessionRepository extends JpaRepository<CheckoutSession, String> {

    /** 按状态取会话（超时清理/对账用） */
    List<CheckoutSession> findAllByStatus(CheckoutSession.Status status);
}
