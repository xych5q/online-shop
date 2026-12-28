package com.group1.onlineshop.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 买家账号（挑战需求 A · A.2.1：允许客户自由注册；迭代 5 增加手机号身份锚）。
 *
 * <p>注册字段：用户名、密码、电话、默认交易地点（选填）。<b>没有姓名字段</b>（A.2.1-10）。
 *
 * <p>规则依据：
 * <ul>
 *   <li>A.2.1-3 用户名是唯一标识，注册时校验唯一性；服务端登录仍保留用户名 + 密码</li>
 *   <li>A.2.1-6 密码长度不少于 8 位、加密存储；<b>强度细则由本组自定</b>（≥8 且至少含字母与数字）</li>
 *   <li>A.2.1-11 用户名长度/字符集/大小写规则由本组自定：3–20 位，字母/数字/下划线，唯一性校验忽略大小写</li>
 *   <li>A.2.1-4 / A.2.1-5 默认交易地点选填、自由文本、只填一个、不参与任何交易流程校验</li>
 *   <li>A.2.1-7 原验收无手机验证码；迭代 5 D5-2 增加「手机号 + 验证码」登录，原用户名密码保留</li>
 *   <li>A.2.1-8 / A.2.1-9 <b>不做</b>修改资料、找回密码、重置密码、注销账号</li>
 * </ul>
 *
 * <p>注意：注册登录是 A 覆盖基线的核心变更（C5 裁决）——基线「免注册 + 口令码」
 * 整条作废，提交购买意向必须处于登录态（A.2.1-1 / A.2.1-2）。
 *
 * <p><b>挑战需求 B 的历史字段改造</b>：买家的「我的订单与历史」（FR-D4）由迭代 2 的
 * 按 {@code Intent.buyerId} 查意向，改为按 {@code Order.buyerId} 查订单——本实体字段不变，
 * 变化落在查询关联（订单仓储 {@code OrderRepository.findAllByBuyerIdOrderByCreatedAtDesc}）。
 * 历史展示「状态或最终结果」，最终结果仅交易完成/已取消，由 Order.status 推导。
 *
 * <p><b>迭代 5（D5-1 / T12）手机号身份锚</b>：Agent+ 下单通过 {@code buyer.phone} 识别账号，
 * 一个手机号只对应一个账号（数据库唯一约束）；历史同号多账号按注册时间最早的一条归属，
 * 自动建号时用户名默认为手机号，撞名再加 {@code _1}、{@code _2} 后缀。手机号本身不因后缀而改变。
 */
@Data
@Entity
@Table(name = "buyer")
public class Buyer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 登录账号名。唯一性校验<b>忽略大小写</b>，显示时保留用户输入的原样。
     * 唯一索引本身区分大小写，故「忽略大小写」在应用层用 lower(username) 查重。
     */
    @Column(nullable = false, unique = true, length = 20)
    private String username;

    /** BCrypt 哈希后的密码 */
    @Column(nullable = false, length = 100)
    private String passwordHash;

    /**
     * 手机号身份锚（迭代 5 D5-1 / T12）：必填且唯一，一个手机号只对应一个账号。
     * 历史同号多账号在查询时按 createdAt 最早归属；自动建号用户名撞名时只改 username，不改本字段。
     */
    @Column(nullable = false, unique = true, length = 20)
    private String phone;

    /** 默认交易地点：选填、自由文本、不参与交易校验（A.2.1-4） */
    @Column(length = 200)
    private String defaultLocation;

    /** 注册时间；卖家侧客户列表按此倒序（A.2.3-1） */
    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    /** 登录态令牌；登录后刷新，旧令牌立即失效（沿用 Seller 的做法） */
    @Column(length = 100)
    private String token;
}
