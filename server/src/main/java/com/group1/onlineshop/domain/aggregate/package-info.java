/**
 * 聚合根包（迭代 4 · C4-2 DDD 骨架）。
 *
 * <p>Order、AfterSale、Shipment 三个聚合根的业务方法由各域负责人写在自己的聚合里，配置管理员只搭骨架、留位置：
 * 订单域（含 pay()、cancel()、confirmReceipt() 与 7 状态流转）归王振涛 W4-1/W4-4；
 * 售后域（AfterSale 申请单三态、withdraw()）归董嘉润 D4-2；
 * 配送域（Shipment 四态单向推进）归林初俊 L4-1。
 * 本包当前不放置实现类，待各域负责人按 SRS 第 7 章 DDD 约定落地。
 */
package com.group1.onlineshop.domain.aggregate;
