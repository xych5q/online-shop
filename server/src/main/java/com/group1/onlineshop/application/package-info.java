/**
 * 应用服务层（迭代 4 · C4-2 DDD 骨架）。
 *
 * <p>职责：编排领域对象完成用例，事务边界在此收口（一个事务只改一个聚合）；
 * 跨对象规则放领域服务（ShippingFeeService、OrderPricingService），不放应用服务（SRS 第 7 章）。
 * 本层允许依赖 Spring 注解；现有 service 包为迭代 1 至 3 遗留，暂不迁入，避免动已验收代码。
 */
package com.group1.onlineshop.application;
