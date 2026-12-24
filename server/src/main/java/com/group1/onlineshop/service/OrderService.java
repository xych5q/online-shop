package com.group1.onlineshop.service;

import com.group1.onlineshop.domain.port.OrderEventPort;
import com.group1.onlineshop.domain.port.PaymentPort;
import com.group1.onlineshop.domain.service.OrderPricingService;
import com.group1.onlineshop.domain.service.PricingBreakdown;
import com.group1.onlineshop.domain.valueobject.Address;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.MemberLevel;
import com.group1.onlineshop.domain.valueobject.Money;
import com.group1.onlineshop.domain.valueobject.PaymentMethod;
import com.group1.onlineshop.domain.valueobject.PaymentRecord;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.CartItem;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderAuditLog;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.Seller;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.CartItemRepository;
import com.group1.onlineshop.repository.OrderAuditLogRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 订单服务（迭代 3 · 挑战需求 B 核心，W3-2/W3-3/W3-4）。
 *
 * <p><b>事务边界（2026-11-18 与林初俊 L3-2 定稿）</b>：本服务是库存动作的<b>唯一发起方</b>，
 * 每次库存联动开一个 {@code @Transactional} 包住「改订单状态 + 多次 deduct/restore」；
 * 商品服务三方法（{@link ProductService#deductStock} / {@link ProductService#restoreStock} /
 * {@link ProductService#refreshSaleStatusAfterRestore}）均为 {@code Propagation.MANDATORY}、
 * 不自开事务、内部悲观锁。多件操作一律<b>按 productId 升序</b>依次调用，避免两笔订单交叉加行锁死锁。
 * 扣减与回补只归本服务一人写，商品服务不开事务（G16）。
 *
 * <p><b>异常约定</b>：{@code deductStock} 库存不足抛 {@link BizException}（RuntimeException），
 * 本服务<b>不在事务方法内 catch 后吞掉</b>，否则整单不回滚；需要失败清单的批量取消，
 * 预校验失败直接返回结果对象（无写入），执行阶段异常照抛回滚。
 *
 * <p><b>迭代 4 · D4-3 地址快照（董嘉润 #59）</b>：下单提供三参入口
 * {@code placeOrder(token, items, addressId)}，旧两参重载委托之并传 null（前端不传也能下单）。
 * {@code addressId} 非空时经 {@link AddressBookService#requireSnapshot} 把地址五字段抄进
 * {@code order.receiver_*}，之后改地址或删地址不影响已下单；越权地址按 404 拦截。
 *
 * <p><b>迭代 4（W4-2/W4-3/W4-4）</b>：状态机 v4 共 7 业务态加已取消终态；
 * 客户取消窗口为前五态（含已支付，原路退款），商家取消窗口为交易完成前全部状态（含 SHIPPING）。
 * 新增支付、确认收货、发货与超时取消均经 Order 聚合的业务方法流转，非法流转由聚合抛领域异常。
 * 领域事件在状态变更处写入聚合，事务提交后 pull 并经 {@link OrderEventPort} 出站，不依赖 Spring Event。
 * 下单方法体内计价明细 → 地址快照 → 状态推进（markPlaced/awaitPayment）三步按序共存；
 * L4-4 计价已接入：OrderPricingService 计算运费/折扣/实付，会员等级取 W4-4 实时累计消费，
 * 首单由历史订单数判定；Buyer 无生日字段，生日月传 null（不触发生日礼遇，也未改 Buyer 骨架）。
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    /** 状态机 v4 全链：严格单向，不回退（W4-1 / SRS §4.2） */
    private static final List<Order.Status> STATUS_CHAIN = List.of(
            Order.Status.PLACED, Order.Status.PENDING_PAYMENT, Order.Status.PAID,
            Order.Status.CONFIRMED, Order.Status.PREPARED, Order.Status.SHIPPING,
            Order.Status.COMPLETED);

    /** 客户取消窗口：前五态（PLACED ~ PREPARED） */
    private static final List<Order.Status> BUYER_CANCELLABLE = STATUS_CHAIN.subList(0, 5);

    /** 商家取消窗口：交易完成前全部状态，含 SHIPPING */
    private static final List<Order.Status> SELLER_CANCELLABLE = STATUS_CHAIN.subList(0, 6);

    /** 订单号时间戳精确到毫秒；配合 4 位随机与进程内递增序号，避免同秒批量下单撞号。 */
    private static final DateTimeFormatter ORDER_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    /** 进程内单调递增序号，与毫秒时间戳组合后同一毫秒内也不会重复。 */
    private static final AtomicLong ORDER_NO_SEQ = new AtomicLong();

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final CartItemRepository cartItemRepository;
    private final BuyerRepository buyerRepository;
    private final ProductRepository productRepository;
    private final OrderAuditLogRepository orderAuditLogRepository;
    private final BuyerService buyerService;
    private final SellerService sellerService;
    private final ProductService productService;
    private final PaymentPort paymentPort;
    private final OrderEventPort orderEventPort;
    private final OrderPricingService orderPricingService;
    private final OrderQueryService orderQueryService;

    /** 待支付超时默认值，可由 application.properties / 启动参数覆盖。 */
    @Value("${order.payment-timeout-hours:24}")
    private long paymentTimeoutHours;

    private final AddressBookService addressBookService;

    // ---------------------------------------------------------------- 下单 O0

    /**
     * 从购物车勾选多件提交下单（O0 转移，US-26）——不带收货地址的旧入口。
     *
     * @see #placeOrder(String, List, Long) 迭代 4 · D4-3 起有了地址簿，前端可带 addressId
     */
    @Transactional
    public Map<String, Object> placeOrder(String token, List<Map<String, Object>> items) {
        return placeOrder(token, items, null);
    }

    /**
     * 从购物车勾选多件提交下单（O0 转移，US-26）。
     *
     * <p>同一事务内完成：逐商品校验在售 → 按 productId 升序扣减（任一 {@link BizException}
     * 整单回滚，G16）→ 生成一笔订单 + 多条明细（FR-D7/B.2.3-1）→ 已勾选条目移出购物车、
     * 未勾选保留（G13/B.2.3-6）。扣至 0 的商品由 deductStock 内部自动下架（FR-C4）。
     * 加购阶段不校验库存、不预占、无快照——校验只发生在本方法（B.2.2-4/5）。
     *
     * <p><b>迭代 4 · D4-3 地址快照（FR-L2 / C.2.3）</b>：{@code addressId} 非空时把该地址的
     * 五个字段抄进 {@code order.receiver_*}，之后改地址或删地址都不影响已下单；
     * 为空时保持迭代 3 口径（{@code location} 记买家注册时的默认交易地点，快照列留空），
     * 前端不传也能下单。越权地址（不属于本人）按 404「地址不存在」拦截。
     */
    @Transactional
    public Map<String, Object> placeOrder(String token, List<Map<String, Object>> items, Long addressId) {
        Buyer buyer = buyerService.requireAuth(token);
        if (items == null || items.isEmpty()) {
            throw new BizException("下单明细不能为空");
        }

        // 合并同商品条目（与购物车条目唯一约定一致），TreeMap 保证 productId 升序（锁排序）
        TreeMap<Long, Integer> merged = new TreeMap<>();
        for (Map<String, Object> item : items) {
            Long productId = toLong(item.get("productId"));
            Integer quantity = toInt(item.get("quantity"));
            if (productId == null) {
                throw new BizException("下单明细缺少 productId");
            }
            if (quantity == null || quantity <= 0) {
                throw new BizException("下单数量必须大于 0");
            }
            merged.merge(productId, quantity, Integer::sum);
        }

        // 逐商品校验在售并取当前价（价格不可变 FR-C11，读操作不加锁；下架/售罄整单拦截，G11/B.2.3-3）
        BigDecimal totalAmount = BigDecimal.ZERO;
        Map<Long, Product> products = new LinkedHashMap<>();
        for (Map.Entry<Long, Integer> entry : merged.entrySet()) {
            Product product = productRepository.findById(entry.getKey())
                    .orElseThrow(() -> new BizException("商品不存在", 404));
            if (product.getStatus() != Product.Status.ON_SALE) {
                throw new BizException("商品「" + product.getName() + "」已下架，不可结算");
            }
            products.put(entry.getKey(), product);
            totalAmount = totalAmount.add(product.getPrice()
                    .multiply(BigDecimal.valueOf(entry.getValue())));
        }

        // 同一事务：按 productId 升序逐件扣减（任一不足 BizException → 整单回滚，不 catch 吞）
        for (Map.Entry<Long, Integer> entry : merged.entrySet()) {
            productService.deductStock(entry.getKey(), entry.getValue());
        }

        // L4-4 计价：商品金额 → 会员等级（W4-4 实时累计消费）→ 首单判定；Buyer 无生日字段故传 null。
        // 实付口径 SRS §4.4：payable = 商品金额 − 优惠 + 运费，运费不参与折扣。
        Money goodsAmount = new Money(totalAmount);
        MemberLevel memberLevel = MemberLevel.fromTotalSpent(
                orderQueryService.sumCompletedSpent(buyer.getId()));
        boolean firstOrder = orderRepository.findAllByBuyerIdOrderByCreatedAtDesc(buyer.getId()).isEmpty();
        PricingBreakdown pricing = orderPricingService.price(goodsAmount, memberLevel, null, firstOrder);

        // 生成一笔订单 + 多条明细（整单一套状态），三个金额字段都按计价结果落库。
        Order order = new Order();
        order.setOrderNo(nextOrderNo());
        order.setBuyerId(buyer.getId());
        order.setLocation(buyer.getDefaultLocation());
        // 迭代 4 · D4-3：有 addressId 就把地址簿内容快照进订单（FR-L2，整单共用一个地址）
        Address snapshot = addressBookService.requireSnapshot(buyer, addressId);
        if (snapshot != null) {
            order.setReceiverName(snapshot.receiver());
            order.setReceiverPhone(snapshot.phone());
            order.setReceiverProvince(snapshot.province());
            order.setReceiverCity(snapshot.city());
            order.setReceiverDetail(snapshot.detail());
        }
        order.setTotalAmount(pricing.payable().amount());
        order.setShippingFee(pricing.shippingFee().amount());
        order.setDiscountAmount(pricing.totalDiscount().amount());
        orderRepository.save(order);
        order.markPlaced();
        order.awaitPayment();
        orderRepository.save(order);
        publishAfterCommit(order.pullEvents());

        for (Map.Entry<Long, Integer> entry : merged.entrySet()) {
            OrderItem item = new OrderItem();
            item.setOrderId(order.getId());
            item.setProductId(entry.getKey());
            item.setQuantity(entry.getValue());
            orderItemRepository.save(item);
        }

        // 已勾选条目移出购物车、未勾选保留（G13）
        for (Long productId : merged.keySet()) {
            cartItemRepository.findByBuyerIdAndProductId(buyer.getId(), productId)
                    .ifPresent(cartItemRepository::delete);
        }

        return Map.of(
                "ok", true,
                "orderId", order.getId(),
                "orderNo", order.getOrderNo(),
                "status", order.getStatus().name(),
                "totalAmount", pricing.payable().amount());
    }

    // ---------------------------------------------------------------- P1 支付

    /**
     * 客户发起模拟支付（W4-2/W4-4）。支付前可换渠道；失败停留待支付、可重试；
     * 成功自动转 PAID、渠道固定、不重复扣库存，并写渠道/流水号/时间/金额（无卡号）。
     */
    @Transactional
    public Map<String, Object> pay(String token, long orderId, String channel, boolean simulateFailure) {
        Buyer buyer = buyerService.requireAuth(token);
        Order order = requireOrder(orderId);
        requireBuyerOwner(order, buyer.getId());

        PaymentMethod method;
        try {
            method = PaymentMethod.fromLabel(channel);
        } catch (RuntimeException e) {
            throw new BizException(e.getMessage());
        }
        Money amount = new Money(order.getTotalAmount());
        PaymentPort.PaymentResult result = paymentPort.pay(amount, method, simulateFailure);
        if (!result.success()) {
            return Map.of("ok", false, "error", "PAYMENT_FAILED",
                    "reason", result.failureReason(), "status", order.getStatus().name());
        }

        PaymentRecord record = new PaymentRecord(method, result.serialNo(), result.paidAt(), amount);
        Order.Status from = order.getStatus();
        order.pay(method, record);
        orderRepository.save(order);
        audit(order, OrderAuditLog.Action.ADVANCE, from, order.getStatus(), "BUYER", buyer.getUsername());
        publishAfterCommit(order.pullEvents());
        return Map.of("ok", true, "orderId", order.getId(), "status", order.getStatus().name(),
                "payment", Map.of("channel", method.name(), "serialNo", record.serialNo(),
                        "paidAt", record.paidAt().toString(), "amount", amount.amount()));
    }

    // ---------------------------------------------------------------- 买家侧查询

    /** 我的订单/历史：按下单时间倒序、每页 10 条（P5）；已取消保留置灰（G4），无「失败」值（B.1.1-9）。 */
    public Map<String, Object> myOrders(String token, int page) {
        Buyer buyer = buyerService.requireAuth(token);
        long total = orderRepository.findAllByBuyerIdOrderByCreatedAtDesc(buyer.getId()).size();
        int cur = clampPage(page, total);
        Page<Order> result = orderRepository.findAllByBuyerIdOrderByCreatedAtDesc(
                buyer.getId(), PageRequest.of(cur - 1, 10));
        Map<String, Object> payload = pagePayload(result.getContent(), result.getTotalElements(), cur);
        MemberLevel level = MemberLevel.fromTotalSpent(
                orderQueryService.sumCompletedSpent(buyer.getId()));
        payload.put("memberLevel", level.level().name());
        return payload;
    }

    // ---------------------------------------------------------------- 买家取消 C1

    /** 买家取消：仅前三个状态可取消（B.1.2-2），不填原因（G2），服务端复检与前端显隐双保险。 */
    @Transactional
    public Map<String, Object> buyerCancel(String token, long orderId) {
        Buyer buyer = buyerService.requireAuth(token);
        Order order = requireOrder(orderId);
        if (!order.getBuyerId().equals(buyer.getId())) {
            throw new BizException("无权操作该订单", 403);
        }
        if (!BUYER_CANCELLABLE.contains(order.getStatus())) {
            throw new BizException(cancelRejectMessage(order));
        }
        cancelOrder(order, buyer.getUsername(), "BUYER", false, false);
        return Map.of("ok", true, "orderId", order.getId(), "status", order.getStatus().name());
    }

    // ---------------------------------------------------------------- R1 客户确认收货

    /**
     * 客户确认收货（W4-4）：仅 SHIPPING 且本人订单可调用，不要求物流已签收；
     * 商家不标记交易完成，终态不再推进、不可取消、不动库存。
     */
    @Transactional
    public Map<String, Object> confirmReceipt(String token, long orderId) {
        Buyer buyer = buyerService.requireAuth(token);
        Order order = requireOrder(orderId);
        requireBuyerOwner(order, buyer.getId());
        Order.Status from = order.getStatus();
        order.confirmReceipt(buyer.getId());
        orderRepository.save(order);
        audit(order, OrderAuditLog.Action.ADVANCE, from, order.getStatus(), "BUYER", buyer.getUsername());
        return Map.of("ok", true, "orderId", order.getId(), "status", order.getStatus().name());
    }

    // ---------------------------------------------------------------- D5-2 收货地址补填/修改

    /**
     * 迭代 5 D5-2：买家在发货前补填/修改订单收货地址。
     *
     * <p>source 三选一：
     * <ul>
     *   <li>{@code addressId}：从买家自己的地址簿复制快照（不写地址簿、不改默认）；</li>
     *   <li>Web 表单：{@code receiver,phone,province,city,detail}（省市可为空）；</li>
     *   <li>ACP 旧桥接：{@code recipient,phone,address}（detail=address，省市空）。</li>
     * </ul>
     * 状态由 Order 聚合守住：发货后/结束后不可改；只改订单快照。
     */
    @Transactional
    public Map<String, Object> updateShippingAddress(String token, long orderId, Map<String, Object> body) {
        Buyer buyer = buyerService.requireAuth(token);
        Order order = requireOrder(orderId);
        requireBuyerOwner(order, buyer.getId());
        if (body == null) {
            throw new BizException("请填写收货地址");
        }
        if (!order.isShippingAddressEditable()) {
            throw new BizException("订单已发货或订单已结束，收货地址不可修改");
        }

        Object rawAddressId = body.get("addressId");
        String addressId = rawAddressId == null ? "" : rawAddressId.toString().trim();
        if (!addressId.isEmpty()) {
            long id;
            try {
                id = Long.parseLong(addressId);
            } catch (NumberFormatException e) {
                throw new BizException("地址编号格式错误");
            }
            Address snapshot = addressBookService.requireSnapshot(buyer, id);
            order.updateShippingAddress(snapshot.receiver(), snapshot.phone(),
                    snapshot.province(), snapshot.city(), snapshot.detail());
        } else {
            String receiver = firstText(body, "receiver", "receiverName", "recipient");
            String phone = firstText(body, "phone", "receiverPhone");
            String province = firstText(body, "province", "receiverProvince");
            String city = firstText(body, "city", "receiverCity");
            String detail = firstText(body, "detail", "receiverDetail", "address");
            if (receiver.isEmpty() && phone.isEmpty() && detail.isEmpty()) {
                throw new BizException("请填写收货地址");
            }
            order.updateShippingAddress(receiver, phone, province, city, detail);
        }
        orderRepository.save(order);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("orderId", order.getId());
        result.put("shippingAddress", shippingAddress(order));
        result.put("addressEditable", order.isShippingAddressEditable());
        return result;
    }

    /**
     * 迭代 5 D5-2：供 ACP Checkout（W5-2）在订单创建后落库单字段 shipping_address。
     * 不新增 ACP 端点；收件人/手机号/地址非空校验与发货前状态锁定由 Order 聚合执行。
     */
    @Transactional
    public void applyShippingAddress(Order order, String recipient, String phone, String address) {
        order.updateShippingAddress(recipient, phone, null, null, address);
        orderRepository.save(order);
    }

    // ---------------------------------------------------------------- 商家侧

    /** 商家订单列表：每页 10、下单时间倒序（P5），可选状态筛选。 */
    public Map<String, Object> sellerOrders(String token, int page, String status) {
        sellerService.requireAuth(token);
        boolean all = status == null || status.isBlank();
        Order.Status parsed = all ? null : parseStatus(status);
        // SRS §5 分页口径：page 从 1 起、越界取末页，与卖家商品列表/历史一致
        long total = all ? orderRepository.count() : orderRepository.countByStatus(parsed);
        int cur = clampPage(page, total);
        Page<Order> result;
        if (all) {
            result = orderRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(cur - 1, 10));
        } else {
            result = orderRepository.findAllByStatusOrderByCreatedAtDesc(
                    parsed, PageRequest.of(cur - 1, 10));
        }
        return pagePayload(result.getContent(), result.getTotalElements(), cur);
    }

    /**
     * 商家推进（A1/A2）：PAID→CONFIRMED→PREPARED；不再推进到 SHIPPING/COMPLETED。
     * A3 走 {@link #ship(String, long, String, String)}，R1 由客户确认收货。
     * 单向逐级、不可跳级回退；推进不改库存；写 P2 审计。
     */
    @Transactional
    public Map<String, Object> advance(String token, long orderId) {
        Seller seller = sellerService.requireAuth(token);
        Order order = requireOrder(orderId);
        Order.Status next = switch (order.getStatus()) {
            case PAID -> Order.Status.CONFIRMED;
            case CONFIRMED -> Order.Status.PREPARED;
            case PREPARED -> throw new BizException("备货完成请调用发货接口录入快递与运单号");
            case SHIPPING -> throw new BizException("开始发货后请等待客户确认收货");
            default -> throw new BizException("当前状态不可由商家推进：" + order.getStatus());
        };
        Order.Status from = order.getStatus();
        order.advanceTo(next);
        orderRepository.save(order);
        audit(order, OrderAuditLog.Action.ADVANCE, from, next, "SELLER", seller.getUsername());
        publishAfterCommit(order.pullEvents());
        return Map.of("ok", true, "orderId", order.getId(), "status", next.name());
    }

    /**
     * A3 发货（W4-4）：商家选快递公司并录运单号，Order 聚合发 OrderShippedEvent；
     * 事务提交后经事件端口交配送独立事务处理，不在本事务内改 Shipment 聚合。
     */
    @Transactional
    public Map<String, Object> ship(String token, long orderId, String carrier, String trackingNo) {
        Seller seller = sellerService.requireAuth(token);
        Order order = requireOrder(orderId);
        Carrier parsedCarrier;
        try {
            parsedCarrier = Carrier.fromLabel(carrier);
        } catch (RuntimeException e) {
            throw new BizException(e.getMessage());
        }
        TrackingNo parsedTrackingNo;
        try {
            parsedTrackingNo = new TrackingNo(trackingNo);
        } catch (RuntimeException e) {
            throw new BizException(e.getMessage());
        }
        Order.Status from = order.getStatus();
        order.ship(parsedCarrier, parsedTrackingNo);
        orderRepository.save(order);
        audit(order, OrderAuditLog.Action.ADVANCE, from, order.getStatus(), "SELLER", seller.getUsername());
        publishAfterCommit(order.pullEvents());
        return Map.of("ok", true, "orderId", order.getId(), "status", order.getStatus().name(),
                "event", "OrderShippedEvent", "carrier", parsedCarrier.name(), "trackingNo", parsedTrackingNo.value());
    }

    /**
     * 商家单笔取消（C2）：交易完成前均可、含开始发货（口径 #2）；不填理由、买家侧不展示（G3）；
     * 回补与买家取消同款同事务。
     */
    @Transactional
    public Map<String, Object> sellerCancel(String token, long orderId) {
        Seller seller = sellerService.requireAuth(token);
        Order order = requireOrder(orderId);
        if (!SELLER_CANCELLABLE.contains(order.getStatus())) {
            throw new BizException(cancelRejectMessage(order));
        }
        cancelOrder(order, seller.getUsername(), "SELLER", true, false);
        return Map.of("ok", true, "orderId", order.getId(), "status", order.getStatus().name());
    }

    /**
     * 商家批量取消（C3，G5 五项口径）。
     *
     * <p>执行前一次性预校验：全部存在、非重复、状态 ∈ 前 4 态；任一不可取消 →
     * <b>整批不执行</b>、返回失败清单（orderId+reason），订单状态与库存全部不变（口径 #2）。
     * 全部通过则<b>同一事务</b>内逐单取消 + 按件回补（productId 升序），事务收尾对涉及商品
     * <b>去重后逐个</b> refresh（每个商品恰好一次，统一判断，口径 #3）。
     * 预校验失败无写入直接返回结构化结果；执行阶段任何异常照抛回滚（不 catch 吞）。
     */
    @Transactional
    public Map<String, Object> batchCancel(String token, List<Long> orderIds) {
        Seller seller = sellerService.requireAuth(token);
        if (orderIds == null || orderIds.isEmpty()) {
            throw new BizException("未选择要取消的订单");
        }

        // 预校验：重复 / 不存在 / 状态不允许，全部收集进失败清单（口径 #2）
        Map<Long, String> failed = new LinkedHashMap<>();
        List<Long> distinct = new ArrayList<>();
        for (Long id : orderIds) {
            if (id == null) {
                continue;
            }
            if (distinct.contains(id)) {
                failed.putIfAbsent(id, "DUPLICATE");
                continue;
            }
            distinct.add(id);
        }
        List<Order> cancellable = new ArrayList<>();
        for (Long id : distinct) {
            if (failed.containsKey(id)) {
                continue;
            }
            java.util.Optional<Order> order = orderRepository.findById(id);
            if (order.isEmpty()) {
                failed.put(id, "NOT_FOUND");
            } else if (!SELLER_CANCELLABLE.contains(order.get().getStatus())) {
                failed.put(id, order.get().getStatus().name());
            } else {
                cancellable.add(order.get());
            }
        }
        if (!failed.isEmpty()) {
            List<Map<String, Object>> failedList = failed.entrySet().stream()
                    .map(e -> Map.<String, Object>of("orderId", e.getKey(), "reason", e.getValue()))
                    .collect(Collectors.toList());
            return Map.of("ok", false, "executed", List.of(), "failed", failedList);
        }

        // 全部可取消：同一事务逐单取消 + 回补 + 统一判断恢复
        List<Long> cancelled = new ArrayList<>();
        for (Order order : cancellable) {
            cancelOrder(order, seller.getUsername(), "SELLER", true, false);
            cancelled.add(order.getId());
        }
        return Map.of("ok", true, "cancelled", cancelled);
    }

    // ---------------------------------------------------------------- 私有：取消与留痕共用

    /**
     * 待支付超时自动取消（W4-3）：默认 24h 可配置，仅 PENDING_PAYMENT；
     * 取消、按件回补与售罄自动下架恢复由 cancelOrder 共用段完成，未支付故无退款。
     */
    @Transactional
    public int cancelTimedOutPayments() {
        LocalDateTime cutoff = LocalDateTime.now().minusHours(paymentTimeoutHours);
        List<Order> expired = orderRepository.findAllByStatus(Order.Status.PENDING_PAYMENT).stream()
                .filter(o -> o.getCreatedAt() != null && o.getCreatedAt().isBefore(cutoff))
                .toList();
        for (Order order : expired) {
            cancelOrder(order, "SYSTEM", "SYSTEM", false, true);
        }
        return expired.size();
    }

    /**
     * 取消共用段（调用方已在事务内）：已支付单先原路退款 → 聚合业务方法置 CANCELLED →
     * 按 productId 升序逐件回补 → 涉及商品去重后逐个 refresh（只恢复售罄自动下架）→
     * 写 P2 审计 → 事务提交后出站领域事件。
     */
    private void cancelOrder(Order order, String operatorName, String operatorType,
                             boolean bySeller, boolean timeout) {
        Order.Status from = order.getStatus();
        String refundSerialNo = null;
        if (order.isPaidState()) {
            PaymentPort.RefundResult refund = paymentPort.refund(
                    currentPaymentRecord(order), new Money(order.getTotalAmount()));
            if (!refund.success()) {
                throw new BizException("原路退款失败：" + refund.failureReason());
            }
            refundSerialNo = refund.serialNo();
        }

        if (timeout) {
            order.cancelOnPaymentTimeout();
        } else if (bySeller) {
            order.cancelBySeller(refundSerialNo);
        } else {
            order.cancelByCustomer(refundSerialNo);
        }
        orderRepository.save(order);

        TreeMap<Long, Integer> restore = new TreeMap<>();
        for (OrderItem item : orderItemRepository.findByOrderId(order.getId())) {
            restore.merge(item.getProductId(), item.getQuantity(), Integer::sum);
        }
        for (Map.Entry<Long, Integer> entry : restore.entrySet()) {
            productService.restoreStock(entry.getKey(), entry.getValue());
        }
        for (Long productId : restore.keySet()) {
            productService.refreshSaleStatusAfterRestore(productId);
        }

        audit(order, OrderAuditLog.Action.CANCEL, from, Order.Status.CANCELLED, operatorType, operatorName);
        publishAfterCommit(order.pullEvents());
    }

    /** 由订单上已落的支付字段重建支付记录，只含渠道/流水号/时间/金额，无卡号。 */
    private PaymentRecord currentPaymentRecord(Order order) {
        if (order.getPaymentMethod() == null || order.getPaymentSerialNo() == null || order.getPaidAt() == null) {
            throw new BizException("支付记录缺失，无法原路退款");
        }
        try {
            return new PaymentRecord(PaymentMethod.valueOf(order.getPaymentMethod()),
                    order.getPaymentSerialNo(), order.getPaidAt(), new Money(order.getTotalAmount()));
        } catch (IllegalArgumentException e) {
            throw new BizException("支付渠道值非法：" + order.getPaymentMethod());
        }
    }

    private void requireBuyerOwner(Order order, Long buyerId) {
        if (!order.getBuyerId().equals(buyerId)) {
            throw new BizException("无权操作该订单", 403);
        }
    }

    /** 事务提交后 pull 出的事件经端口出站；不依赖 Spring Event。 */
    private void publishAfterCommit(List<Object> events) {
        if (events.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    events.forEach(orderEventPort::publish);
                }
            });
        } else {
            events.forEach(orderEventPort::publish);
        }
    }

    private Order requireOrder(long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new BizException("订单不存在", 404));
    }

    private String cancelRejectMessage(Order order) {
        if (order.getStatus() == Order.Status.COMPLETED) {
            return "交易已完成，不可取消";
        }
        if (order.getStatus() == Order.Status.CANCELLED) {
            return "订单已取消";
        }
        return "开始发货后买家不可取消";
    }

    private void audit(Order order, OrderAuditLog.Action action,
                       Order.Status from, Order.Status to, String operatorType, String operatorName) {
        OrderAuditLog log = new OrderAuditLog();
        log.setOrderId(order.getId());
        log.setOrderNo(order.getOrderNo());
        log.setAction(action);
        log.setFromStatus(from.name());
        log.setToStatus(to.name());
        log.setOperatorType(operatorType);
        log.setOperatorName(operatorName);
        orderAuditLogRepository.save(log);
    }

    /**
     * 订单号：ORD + 毫秒时间戳 + 4 位随机 + 6 位进程内递增序号。
     * 生成后先查重一次，命中则重新生成一次；最终仍由 orders.order_no 唯一约束兜底。
     */
    private String nextOrderNo() {
        String candidate = rawOrderNo();
        if (orderRepository.existsByOrderNo(candidate)) {
            candidate = rawOrderNo();
        }
        return candidate;
    }

    private String rawOrderNo() {
        long seq = ORDER_NO_SEQ.updateAndGet(v -> v >= 999_999L ? 1L : v + 1L);
        return "ORD" + LocalDateTime.now().format(ORDER_NO_FMT)
                + String.format(Locale.ROOT, "%04d", ThreadLocalRandom.current().nextInt(0, 10_000))
                + String.format(Locale.ROOT, "%06d", seq);
    }

    /**
     * 列表出参组装：订单 + 明细（名称/单价读商品当前值，FR-C11 不冗余）+ 下单客户（FR-S5）
     * + 售后联调字段（orderItemId / completedAt / memberLevel，见接口设计 v4 §2.6）。
     */
    private Map<String, Object> pagePayload(List<Order> orders, long total, int page) {
        List<Long> orderIds = orders.stream().map(Order::getId).collect(Collectors.toList());
        List<Long> buyerIds = orders.stream().map(Order::getBuyerId).distinct().collect(Collectors.toList());
        Map<Long, Buyer> buyers = buyerRepository.findAllById(buyerIds).stream()
                .collect(Collectors.toMap(Buyer::getId, Function.identity()));
        Map<Long, List<OrderItem>> itemsByOrder = orderItemRepository.findByOrderIdIn(orderIds)
                .stream().collect(Collectors.groupingBy(OrderItem::getOrderId));
        List<Long> productIds = itemsByOrder.values().stream()
                .flatMap(List::stream).map(OrderItem::getProductId).distinct().collect(Collectors.toList());
        Map<Long, Product> products = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        // 售后期 14/30 天由会员等级决定；按每笔订单的下单客户实时汇总，不回写 Buyer。
        Map<Long, String> memberLevelByBuyer = new LinkedHashMap<>();
        for (Long buyerId : buyerIds) {
            memberLevelByBuyer.put(buyerId, MemberLevel.fromTotalSpent(
                    orderQueryService.sumCompletedSpent(buyerId)).level().name());
        }

        List<Map<String, Object>> items = orders.stream().map(order -> {
            List<Map<String, Object>> detail = itemsByOrder
                    .getOrDefault(order.getId(), List.of()).stream()
                    .map(oi -> {
                        Product product = products.get(oi.getProductId());
                        return Map.<String, Object>of(
                                "orderItemId", oi.getId(),
                                "productId", oi.getProductId(),
                                "productName", product == null ? "" : product.getName(),
                                "unitPrice", product == null ? BigDecimal.ZERO : product.getPrice(),
                                "quantity", oi.getQuantity());
                    })
                    .collect(Collectors.toList());
            Buyer buyer = buyers.get(order.getBuyerId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderId", order.getId());
            row.put("orderNo", order.getOrderNo());
            // FR-S5「下单客户」按线框 us23 取用户名；账号已删时用空串，不让 Map.of 抛 NPE
            row.put("buyerUsername", buyer == null ? "" : buyer.getUsername());
            row.put("status", order.getStatus().name());
            row.put("totalAmount", order.getTotalAmount());
            row.put("shippingFee", order.getShippingFee());
            row.put("discountAmount", order.getDiscountAmount());
            row.put("memberLevel", memberLevelByBuyer.get(order.getBuyerId()));
            row.put("createdAt", order.getCreatedAt().toString());
            row.put("completedAt", completedAt(order));
            row.put("shippingAddress", shippingAddress(order));
            row.put("addressEditable", order.isShippingAddressEditable());
            row.put("items", detail);
            return row;
        }).collect(Collectors.toList());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", true);
        payload.put("page", page);
        payload.put("totalPages", (int) Math.max(1, (total + 9) / 10));
        payload.put("pageSize", 10);
        payload.put("total", total);
        payload.put("items", items);
        return payload;
    }

    /**
     * 交易完成时间：P1 口径订单表只有 createdAt，完成时间从订单审计日志取
     * 最近一次 toStatus=COMPLETED 的记录；历史订单无审计日志时退化用订单创建时间。
     */
    private String completedAt(Order order) {
        if (order.getStatus() != Order.Status.COMPLETED) {
            return null;
        }
        return orderAuditLogRepository.findAllByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .filter(log -> "COMPLETED".equals(log.getToStatus()))
                .map(log -> log.getCreatedAt().toString())
                .findFirst()
                .orElse(order.getCreatedAt().toString());
    }

    /** 迭代 5 D5-2：订单收货地址快照；无有效地址时返回 null（前端显示“未填写收货地址”）。 */
    private Map<String, Object> shippingAddress(Order order) {
        if (!order.hasValidShippingAddress()) {
            return null;
        }
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("receiver", order.getReceiverName());
        address.put("phone", order.getReceiverPhone());
        address.put("province", order.getReceiverProvince());
        address.put("city", order.getReceiverCity());
        address.put("detail", order.getReceiverDetail());
        address.put("fullText", shippingAddressText(order));
        return address;
    }

    private String shippingAddressText(Order order) {
        String province = order.getReceiverProvince() == null ? "" : order.getReceiverProvince();
        String city = order.getReceiverCity() == null ? "" : order.getReceiverCity();
        String detail = order.getReceiverDetail() == null ? "" : order.getReceiverDetail();
        return province + city + detail + "（" + order.getReceiverName()
                + " " + order.getReceiverPhone() + "）";
    }

    /** 页码从 1 起、越界取末页（SRS §5 分页口径） */
    private int clampPage(int page, long total) {
        int last = (int) Math.max(1, (total + 9) / 10);
        return Math.min(Math.max(page, 1), last);
    }

    private Order.Status parseStatus(String status) {
        try {
            return Order.Status.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BizException("非法状态筛选值：" + status);
        }
    }

    private Long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private Integer toInt(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private String firstText(Map<String, Object> body, String... keys) {
        for (String key : keys) {
            Object value = body.get(key);
            if (value != null && !value.toString().trim().isEmpty()) {
                return value.toString().trim();
            }
        }
        return "";
    }
}
