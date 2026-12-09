package com.group1.onlineshop.domain.repository;

import java.util.List;
import java.util.Optional;

/**
 * 领域仓储顶层接口（迭代 4 · C4-2 DDD 骨架；SRS 第 7 章 DDD 约定第 7 条）。
 *
 * <p>约定：仓储接口定义在 domain 层，实现在 infrastructure 层；返回聚合而不是数据库 PO；
 * domain 层零 Spring、JPA 注解。本接口只声明领域需要的存取语义，不含任何框架注解。
 * 各聚合的具体仓储接口继承本接口（如订单、售后、配送各自一个），由对应域负责人在 domain 层声明、
 * 在 infrastructure 层用 Spring Data 实现并在实现里完成 PO 与聚合的双向映射。
 *
 * @param <A> 聚合根类型
 * @param <I> 聚合根标识类型
 */
public interface DomainRepository<A, I> {

    /** 按标识取聚合，不存在返回空 */
    Optional<A> findById(I id);

    /** 保存聚合（新增或更新），返回保存后的聚合 */
    A save(A aggregate);

    /** 取全部聚合，供列表类领域服务使用 */
    List<A> findAll();
}
