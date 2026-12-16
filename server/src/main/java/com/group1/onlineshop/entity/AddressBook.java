package com.group1.onlineshop.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 收货地址簿（迭代 4 · D4-3，挑战需求 C 的 C.2.3「多个收货地址 + 选默认」）。
 *
 * <p>需求原文只说「客户可以配置多个收货地址，可以选择其中一个作为默认地址」，其余口径
 * （数量上限、字段清单、默认标记、快照绑定）由本组裁定，写在 SRS v1.8 第 6 章与
 * Wiki《接口设计（迭代 4）》第 5 节，此处只做落库：
 * <ul>
 *   <li><b>上限 10 个</b>：第 11 个提交即拦截（本组裁定，防止下拉框不可用）</li>
 *   <li><b>至少保留 1 个</b>：只剩一个时禁止删除；删除默认地址前须先指定新默认（FR-D13）</li>
 *   <li><b>唯一默认</b>：同一账号任意时刻最多一条 {@code is_default = true}，
 *       由服务层在同一事务内先清后置，不靠数据库唯一索引</li>
 *   <li><b>快照绑定</b>：下单时把本表五个字段抄进 {@code order.receiver_*}，
 *       之后改地址或删地址都不影响已下单（FR-L2 / FR-D13）</li>
 * </ul>
 *
 * <p>与 {@code domain.valueobject.Address}（C4-2 DDD 骨架）的关系：值对象负责「五个字段
 * 齐全且非空」的校验与 {@code fullText()} 拼接，本实体负责归属（{@code buyerId}）、
 * 默认标记与标签——值对象不持有 id，正好用于订单快照。
 *
 * <p>建表沿用工程口径：Hibernate {@code ddl-auto=update} 原地建表，无 SQL 迁移脚本。
 */
@Data
@Entity
@Table(name = "address_book", indexes = @Index(name = "idx_address_book_buyer", columnList = "buyer_id"))
public class AddressBook {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属账号；地址按账号隔离，换设备一致（FR-D3） */
    @Column(name = "buyer_id", nullable = false)
    private Long buyerId;

    /** 收货人姓名（≤20 字） */
    @Column(nullable = false, length = 20)
    private String receiver;

    /** 收货人手机号：11 位数字，用于配送联系 */
    @Column(nullable = false, length = 20)
    private String phone;

    /** 省（含直辖市时与 city 同值） */
    @Column(nullable = false, length = 20)
    private String province;

    /** 市 */
    @Column(nullable = false, length = 20)
    private String city;

    /** 详细地址（≤100 字） */
    @Column(nullable = false, length = 100)
    private String detail;

    /** 标签：家 / 公司 / 学校等，选填，≤10 字 */
    @Column(length = 10)
    private String tag;

    /**
     * 是否默认地址。字段名不用 {@code isDefault} 是为了避开 Lombok 对
     * {@code Boolean isXxx} 生成的 {@code getIsXxx/setIsXxx} 与 Jackson 序列化名的歧义。
     */
    @Column(name = "is_default", nullable = false)
    private Boolean defaultAddress = Boolean.FALSE;

    /** 创建时间：列表按默认优先、其次新建在前排序 */
    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
