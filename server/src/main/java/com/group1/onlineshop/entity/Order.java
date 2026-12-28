package com.group1.onlineshop.entity;

import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.PaymentMethod;
import com.group1.onlineshop.domain.valueobject.PaymentRecord;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import com.group1.onlineshop.exception.OrderStateException;
import jakarta.persistence.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 订单：买家从购物车勾选多件提交后生成的一笔交易记录，含多条 {@link OrderItem} 明细，
 * 整单共用一套状态（SRS FR-D7、D5）。下单时按件数扣减库存，取消时按原件数回补。
 *
 * <p><b>订单状态机 v4</b>（SRS v1.8 §4.2、W4-1）：七个业务状态严格单向线性推进，不允许回退；
 * 另有终态「已取消」。客户下单后系统自动进入待支付，支付成功进入已支付，商家推进到开始发货后
 * 由客户确认收货才进入交易完成（商家不标记完成）。
 * <pre>
 * PLACED 下单 → PENDING_PAYMENT 待支付 → PAID 已支付 → CONFIRMED 商家确认 → PREPARED 备货完成 → SHIPPING 开始发货 → COMPLETED 交易完成
 *    \              \                    \              \                  \                  \
 *     +--------------+--------------------+--------------+------------------+------------------+→ CANCELLED 已取消（终态）
 * </pre>
 * 客户取消窗口为前五态（含已支付，原路退款），商家取消窗口为交易完成前全部状态（含 SHIPPING）；
 * 待支付超时是唯一系统自动取消场景。迭代 3 的「5 业务态」口径由本版替换，归档页不改。
 *
 * <p>最终结果只有「交易完成」或「已取消」二值（SRS FR-D4），「失败」不再保留；
 * 由状态推导（COMPLETED→交易完成，CANCELLED→已取消），故不单独存字段。
 *
 * <p>不建数据库外键（沿用本项目 id 引用风格）：{@code buyerId} 指向 Buyer，有效性由应用层保证。
 * 价格不设快照（FR-C11）：商品发布后价格不可改，明细显示商品当前价格，故订单不冗余单价。
 *
 * <p><b>时间字段（P1，C3-2）</b>：订单只记 {@code createdAt} 一个时间字段，各状态变更时间不落库，
 * 审计走 P2 日志。原 {@code updatedAt}（状态推进时间）与 {@code cancelledAt}（取消时间）已按
 * 2026-11-18 状态机 v3 的 P1 口径删除；取消与推进时间如需追溯从 P2 操作日志取，不在订单表冗余。
 */
@Data
@Entity
@Table(name = "orders")
public class Order {

    public enum Status {
        /** 客户下单，库存已按件扣减 */
        PLACED,
        /** 待支付，下单后系统自动进入；超时可自动取消 */
        PENDING_PAYMENT,
        /** 已支付，支付成功自动进入；不重复扣库存 */
        PAID,
        /** 商家确认 */
        CONFIRMED,
        /** 备货完成 */
        PREPARED,
        /** 开始发货（客户自此不可取消，商家仍可取消） */
        SHIPPING,
        /** 交易完成（终态，由客户确认收货触发，不产生库存动作） */
        COMPLETED,
        /** 已取消（终态，库存按原件数回补，已支付原路退款） */
        CANCELLED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 订单号，全局唯一，展示与检索用 */
    @Column(nullable = false, unique = true, length = 40)
    private String orderNo;

    /** 下单客户 id（Buyer.id） */
    @Column(nullable = false)
    private Long buyerId;

    /** 下单时共用的默认交易地点（FR-D7，不填，取账号默认地点的一次快照） */
    @Column(length = 200)
    private String location;

    /** 订单总金额（下单时按各明细件数 × 商品当前价计算） */
    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PLACED;

    /** 下单时间；买家历史与卖家订单列表按此倒序（FR-D4、FR-S5）。P1：订单唯一时间字段 */
    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    // ============================================================================
    // 迭代 4（C4-2 DDD 骨架）扩展字段：收货地址快照 + 支付记录字段。
    // 只追加字段，不改上方迭代 1 至 3 已验收字段与状态机；状态机 7 状态改造归王振涛 W4-1，
    // 支付业务方法（pay/refund）归王振涛 W4-2/W4-4，应用服务不改本类既有逻辑。
    // 全部 nullable=true：旧库 ddl-auto=update 原地加列时已有行填 null，不清库即可启动（SRS 原地迁移要求）。
    // ============================================================================

    /** 收货地址快照·收件人（FR-L2，下单时选定整单共用） */
    @Column(length = 80)
    private String receiverName;

    /** 收货地址快照·联系电话（FR-L2） */
    @Column(length = 40)
    private String receiverPhone;

    /** 收货地址快照·省（FR-L2） */
    @Column(length = 60)
    private String receiverProvince;

    /** 收货地址快照·市（FR-L2） */
    @Column(length = 60)
    private String receiverCity;

    /** 收货地址快照·详细地址（FR-L2） */
    @Column(length = 240)
    private String receiverDetail;

    /** 支付渠道类型（FR-P2、FR-P5）：存 PaymentMethod 枚举名，如 ALIPAY */
    @Column(length = 30)
    private String paymentMethod;

    /** 支付流水号（FR-P5，模拟支付，不存卡号） */
    @Column(length = 80)
    private String paymentSerialNo;

    /** 支付时间（FR-P5） */
    private LocalDateTime paidAt;

    /** 退款流水号（FR-P4，原路退回，取消与退款一体动作） */
    @Column(length = 80)
    private String refundSerialNo;

    /** 配送费（FR-X1，满 100 元免、未满固定 8 元，后台可配；买家承担）。null 表示迭代 1 至 3 旧单无此明细 */
    @Column(precision = 10, scale = 2)
    private BigDecimal shippingFee;

    /** 优惠金额（FR-X2 会员折扣、FR-X4 生日礼遇、FR-X5 新客立减；只作用于商品金额）。null 表示旧单无此明细 */
    @Column(precision = 10, scale = 2)
    private BigDecimal discountAmount;

    /**
     * 智能体结算会话 id（迭代 5 · Agent+ 阶段 3，T13）：来源天然区分，null 即 Web 订单，
     * 非空即智能体订单，管理页可按此筛选。不另加「来源」字段。
     * nullable 保证旧库 ddl-auto=update 原地加列时已有行填 null，不清库。
     */
    @Column(length = 64, unique = true)
    private String checkoutSessionId;

    // 订单实付口径（SRS 4.4）：实付总额 = 商品金额 + shippingFee − discountAmount，存于 totalAmount。
    // 运费不参与售后退款（FR-A4、C26）。旧单两字段为 null 时按 0 处理，实付即商品金额。

    // ============================================================================
    // 迭代 4 W4-1 / W4-2 / W4-4 领域行为（王振涛）
    // 新增流转一律走下列业务方法；@Data 的 setter 仅为 JPA 与迭代 1~3 既有测试夹具保留，
    // 迭代 4 应用服务不再用 setter 改状态。非法流转抛 OrderStateException。
    // ============================================================================

    /** 客户取消窗口：前五态（含已支付，需原路退款）。 */
    private static final Set<Status> CUSTOMER_CANCELLABLE =
            Set.of(Status.PLACED, Status.PENDING_PAYMENT, Status.PAID, Status.CONFIRMED, Status.PREPARED);

    /** 商家取消窗口：交易完成前全部状态，含 SHIPPING。 */
    private static final Set<Status> SELLER_CANCELLABLE =
            Set.of(Status.PLACED, Status.PENDING_PAYMENT, Status.PAID, Status.CONFIRMED,
                    Status.PREPARED, Status.SHIPPING);

    /** 已支付态集合：取消时需要原路退款并写退款流水号。 */
    private static final Set<Status> PAID_STATES =
            Set.of(Status.PAID, Status.CONFIRMED, Status.PREPARED, Status.SHIPPING);

    /** 领域事件缓冲：与状态变更写在一起，由应用服务 pull 后走独立事务，不依赖 Spring Event。 */
    @Transient
    private final transient List<Object> domainEvents = new ArrayList<>();

    public record OrderPlacedEvent(Long orderId) { }

    public record OrderPaidEvent(Long orderId, PaymentRecord paymentRecord) { }

    public record OrderShippedEvent(Long orderId, Carrier carrier, TrackingNo trackingNo) { }

    public record OrderCancelledEvent(Long orderId, Status fromStatus) { }

    /** 取出并清空聚合事件，应用服务在事务提交后按序发布。 */
    public List<Object> pullEvents() {
        List<Object> events = List.copyOf(domainEvents);
        domainEvents.clear();
        return events;
    }

    /** O0：订单落库后标记初始态并登记下单事件。 */
    public void markPlaced() {
        if (status != Status.PLACED) {
            throw new OrderStateException("订单已不在初始态：" + status);
        }
        domainEvents.add(new OrderPlacedEvent(id));
    }

    /** O1：下单成功后系统自动进入待支付。 */
    public void awaitPayment() {
        requireStatus(Status.PLACED, "仅客户下单态可进入待支付");
        status = Status.PENDING_PAYMENT;
    }

    /** P1：支付成功。渠道在成功后固定，不重复扣库存。 */
    public void pay(PaymentMethod method, PaymentRecord record) {
        requireStatus(Status.PENDING_PAYMENT, "仅待支付订单可支付");
        if (method == null || record == null || record.method() != method) {
            throw new OrderStateException("支付渠道与支付记录不一致");
        }
        if (totalAmount == null || record.amount() == null
                || record.amount().amount().compareTo(totalAmount) != 0) {
            throw new OrderStateException("支付金额与订单实付金额不一致");
        }
        this.paymentMethod = method.name();
        this.paymentSerialNo = record.serialNo();
        this.paidAt = record.paidAt();
        this.status = Status.PAID;
        domainEvents.add(new OrderPaidEvent(id, record));
    }

    /** A1/A2：商家逐级推进，仅 PAID→CONFIRMED、CONFIRMED→PREPARED。 */
    public void advanceTo(Status next) {
        boolean allowed = (status == Status.PAID && next == Status.CONFIRMED)
                || (status == Status.CONFIRMED && next == Status.PREPARED);
        if (!allowed) {
            throw new OrderStateException("商家仅可从已支付逐级推进到备货完成，当前状态：" + status);
        }
        status = next;
    }

    /** A3：商家发货，写运单信息并发 OrderShippedEvent，交由独立事务创建/推进配送。 */
    public void ship(Carrier carrier, TrackingNo trackingNo) {
        requireStatus(Status.PREPARED, "仅备货完成订单可发货");
        if (!hasValidShippingAddress()) {
            throw new OrderStateException("订单缺少有效收货地址，请先补全后再发货");
        }
        if (carrier == null || trackingNo == null) {
            throw new OrderStateException("发货必须选快递公司并录运单号");
        }
        status = Status.SHIPPING;
        domainEvents.add(new OrderShippedEvent(id, carrier, trackingNo));
    }

    /** 迭代 5 D5-2：发货前可修改收货地址（PLACED ~ PREPARED），发货后锁定。 */
    public boolean isShippingAddressEditable() {
        return CUSTOMER_CANCELLABLE.contains(status);
    }

    /** 发货前必须已有有效收货地址；省份/城市可空，兼容 ACP 的单字段 shipping_address.address。 */
    public boolean hasValidShippingAddress() {
        return hasText(receiverName) && hasText(receiverPhone) && hasText(receiverDetail);
    }

    /**
     * 迭代 5 D5-2：补填/修改本订单的收货地址快照。
     *
     * <p>只改订单自身快照，不写地址簿、不改默认地址；原地址快照仍可被订单展示。
     * 状态规则由本聚合统一守住：发货后（含 COMPLETED/CANCELLED）不可修改。
     */
    public void updateShippingAddress(String receiverName, String receiverPhone,
                                      String receiverProvince, String receiverCity, String receiverDetail) {
        if (!isShippingAddressEditable()) {
            throw new OrderStateException("订单已发货或已结束，收货地址不可修改");
        }
        String rec = requireAddressText(receiverName, "收货人", 80);
        String tel = requireAddressText(receiverPhone, "联系电话", 40);
        if (!tel.matches("\\d{11}")) {
            throw new OrderStateException("手机号必须是 11 位数字");
        }
        String province = optionalAddressText(receiverProvince, "省份", 60);
        String city = optionalAddressText(receiverCity, "城市", 60);
        String detail = requireAddressText(receiverDetail, "详细地址", 240);
        this.receiverName = rec;
        this.receiverPhone = tel;
        this.receiverProvince = province;
        this.receiverCity = city;
        this.receiverDetail = detail;
    }

    /** R1：客户确认收货，仅 SHIPPING 且本人订单；不要求物流已签收。 */
    public void confirmReceipt(Long operatorBuyerId) {
        requireStatus(Status.SHIPPING, "仅开始发货订单可确认收货");
        if (operatorBuyerId == null || !operatorBuyerId.equals(buyerId)) {
            throw new OrderStateException("仅下单客户可确认收货");
        }
        status = Status.COMPLETED;
    }

    /** C1 客户取消：前五态；已支付单必须带原路退款流水号。 */
    public void cancelByCustomer(String refundSerialNo) {
        cancel(CUSTOMER_CANCELLABLE, refundSerialNo);
    }

    /** C2 商家取消：交易完成前全部状态；含 SHIPPING。 */
    public void cancelBySeller(String refundSerialNo) {
        cancel(SELLER_CANCELLABLE, refundSerialNo);
    }

    /** C3 待支付超时：唯一系统自动取消场景；未支付故无退款。 */
    public void cancelOnPaymentTimeout() {
        requireStatus(Status.PENDING_PAYMENT, "仅待支付订单可超时自动取消");
        cancel(Set.of(Status.PENDING_PAYMENT), null);
    }

    /** 当前是否处于需要原路退款的已支付态。 */
    public boolean isPaidState() {
        return PAID_STATES.contains(status);
    }

    private void cancel(Set<Status> allowed, String refundSerialNo) {
        if (!allowed.contains(status)) {
            throw new OrderStateException("当前状态不可取消：" + status);
        }
        Status from = status;
        if (isPaidState()) {
            if (refundSerialNo == null || refundSerialNo.isBlank()) {
                throw new OrderStateException("已支付订单取消必须记录原路退款流水号");
            }
            this.refundSerialNo = refundSerialNo.trim();
        }
        status = Status.CANCELLED;
        domainEvents.add(new OrderCancelledEvent(id, from));
    }

    private void requireStatus(Status expected, String message) {
        if (status != expected) {
            throw new OrderStateException(message + "，当前状态：" + status);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String requireAddressText(String value, String label, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            throw new OrderStateException(label + "不能为空");
        }
        if (text.length() > maxLength) {
            throw new OrderStateException(label + "不能超过 " + maxLength + " 个字");
        }
        return text;
    }

    private static String optionalAddressText(String value, String label, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.length() > maxLength) {
            throw new OrderStateException(label + "不能超过 " + maxLength + " 个字");
        }
        return text.isEmpty() ? null : text;
    }
}
