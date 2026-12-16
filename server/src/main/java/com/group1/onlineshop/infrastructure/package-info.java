/**
 * 基础设施层（迭代 4 · C4-2 DDD 骨架）。
 *
 * <p>职责：实现 domain 层声明的仓储接口，完成聚合与数据库 PO 的双向映射；
 * 依赖 Spring Data JPA 与 MySQL，承载 Persistence 适配（SRS 第 7 章 DDD 约定第 7 条：仓储接口在 domain、实现在 infrastructure）。
 * 现有 repository 包为迭代 1 至 3 遗留的 Spring Data 接口，暂保留，由各域负责人在本包新增聚合仓储实现。
 */
package com.group1.onlineshop.infrastructure;
