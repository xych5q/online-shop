package com.group1.onlineshop.service;

import com.group1.onlineshop.agent.AgentException;
import com.group1.onlineshop.domain.port.AgentBuyerPort;
import com.group1.onlineshop.domain.port.AgentInventoryPort;
import com.group1.onlineshop.domain.port.StockLine;
import com.group1.onlineshop.entity.CheckoutSession;
import com.group1.onlineshop.entity.CheckoutSessionItem;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.repository.CheckoutSessionItemRepository;
import com.group1.onlineshop.repository.CheckoutSessionRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 结算会话完成与取消（迭代 5 · Agent+ 阶段 3，王振涛 W5-2/W5-3）。
 *
 * <p><b>W5-2 complete（方案 A，见 L5-3/W5-2 契约）</b>：独立建单、不走
 * {@link OrderService#placeOrder} 的扣减循环，按「幂等/锁价校验 →
 * {@link AgentInventoryPort#deductForAgent} 原子扣减 → 建 Order + OrderItem →
 * 置 session completed」顺序在同一事务内完成；任一异常（含
 * {@link com.group1.onlineshop.exception.StockNotEnoughException}）整单回滚，
 * session 保持 in_progress 可复用（§5.5）。
 *
 * <p><b>两层状态机（T10、T13）</b>：session {@code in_progress → completed / canceled}；
 * 订单业务状态走挑战 C 的 7 状态机，complete 后进「待支付」（PENDING_PAYMENT），
 * 24h 超时未付由 {@link OrderService#cancelTimedOutPayments} 统一取消回补；
 * 订单带 {@code checkout_session_id} 可溯源，来源不另加字段。
 *
 * <p><b>幂等（T5）</b>：本服务负责会话级幂等——同一会话换 key 重复 complete 返回
 * {@code 409 ORDER_ALREADY_EXISTS} 带原订单；同 key 重放返回缓存的 complete 响应并带
 * {@code Idempotent-Replayed: true}。商户级幂等缓存与请求头校验由陈星宇 C5-1 中间件负责。
 * 异键并发 complete 由 {@code orders.checkout_session_id} 唯一约束保证只出一单。
 */
@Service
@RequiredArgsConstructor
public class CheckoutCompletionService {

    private static final DateTimeFormatter ORDER_NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final AtomicLong ORDER_NO_SEQ = new AtomicLong();

    private final CheckoutSessionRepository sessionRepository;
    private final CheckoutSessionItemRepository itemRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AgentInventoryPort agentInventoryPort;
    private final AgentBuyerPort agentBuyerPort;
    private final CheckoutSessionService sessionService;

    /** complete 结果：status（200/409）、是否重放（决定 Idempotent-Replayed 头）、响应体 */
    public record CompleteResult(int status, boolean replayed, Map<String, Object> body) {
    }

    /**
     * 完成下单（W5-2）。
     *
     * @param id             会话 id
     * @param body           complete 请求体（buyer、shipping_address）
     * @param idempotencyKey 请求头 Idempotency-Key
     * @param baseUrl        公网 Base URL（拼 permalink_url）
     */
    @Transactional
    public CompleteResult complete(String id, Map<String, Object> body, String idempotencyKey, String baseUrl) {
        CheckoutSession session = sessionService.requireSession(id);

        // 终态幂等判定：同 key 重放返回原响应；换 key 返回 409 ORDER_ALREADY_EXISTS 带原订单
        if (session.getStatus() != CheckoutSession.Status.IN_PROGRESS) {
            return replayOrConflict(session, idempotencyKey, baseUrl);
        }

        // buyer.phone 实际必填（§5.2 硬约束），缺失 400 INVALID_PARAMS
        String phone = extractPhone(body, session);
        if (phone == null) {
            throw AgentException.invalidParams("缺少 buyer.phone", "$.buyer.phone");
        }

        // 手机号身份锚：已注册归属原账号，未注册自动建号（T12，D5-1）
        Long buyerId = agentBuyerPort.resolveOrCreateByPhone(phone);

        // 按 line_items 顺序组装扣减行；L5-3 内部按 productId 升序加悲观锁，异常带原始 lineIndex
        List<CheckoutSessionItem> items = itemRepository.findAllBySessionIdOrderByIdAsc(id);
        List<StockLine> lines = new ArrayList<>();
        for (CheckoutSessionItem item : items) {
            lines.add(new StockLine(item.getProductId(), item.getQuantity()));
        }

        // 原子扣减：整单成功或整单回滚，失败抛 StockNotEnoughException，session 保持 in_progress
        agentInventoryPort.deductForAgent(lines);

        // 独立建单（不扣库存、不删购物车、不重新计价）：按锁定价生成订单，进「待支付」
        Order order = new Order();
        order.setOrderNo(nextOrderNo());
        order.setBuyerId(buyerId);
        order.setCheckoutSessionId(id);
        order.setTotalAmount(session.getTotalAmount());
        order.setShippingFee(java.math.BigDecimal.ZERO);
        order.setDiscountAmount(java.math.BigDecimal.ZERO);
        applyShippingAddress(order, body);
        order.markPlaced();
        order.awaitPayment();
        orderRepository.save(order);

        for (CheckoutSessionItem item : items) {
            OrderItem oi = new OrderItem();
            oi.setOrderId(order.getId());
            oi.setProductId(item.getProductId());
            oi.setQuantity(item.getQuantity());
            orderItemRepository.save(oi);
        }

        session.markCompleted(order.getId(), idempotencyKey);
        sessionRepository.save(session);

        return new CompleteResult(200, false, completeBody(session, items, order, baseUrl));
    }

    /** 取消结算会话（W5-3）：仅 in_progress 可取消；已 completed / canceled 返回 405 SESSION_NOT_CANCELABLE。 */
    @Transactional
    public Map<String, Object> cancel(String id, String baseUrl) {
        CheckoutSession session = sessionService.requireSession(id);
        if (session.getStatus() != CheckoutSession.Status.IN_PROGRESS) {
            throw new AgentException(HttpStatus.METHOD_NOT_ALLOWED, "invalid_request", "SESSION_NOT_CANCELABLE",
                    "结算会话不可取消：" + session.getStatus(), "$.path.id");
        }
        session.markCanceled();
        sessionRepository.save(session);
        return sessionService.authoritativeState(session, baseUrl);
    }

    // ---------------------------------------------------------------- 私有

    /** 终态会话：同 key 重放返回原响应（200 + replayed）；换 key 返回 409 ORDER_ALREADY_EXISTS 带原订单。 */
    private CompleteResult replayOrConflict(CheckoutSession session, String idempotencyKey, String baseUrl) {
        if (session.getStatus() != CheckoutSession.Status.COMPLETED || session.getCompletedOrderId() == null) {
            throw new AgentException(HttpStatus.METHOD_NOT_ALLOWED, "invalid_request", "SESSION_NOT_CANCELABLE",
                    "结算会话已取消，不可完成", "$.path.id");
        }
        Order order = orderRepository.findById(session.getCompletedOrderId())
                .orElseThrow(() -> AgentException.internal("原订单不存在"));
        List<CheckoutSessionItem> items = itemRepository.findAllBySessionIdOrderByIdAsc(session.getId());
        Map<String, Object> body = completeBody(session, items, order, baseUrl);
        boolean sameKey = idempotencyKey != null && idempotencyKey.equals(session.getCompletedIdempotencyKey());
        return sameKey
                ? new CompleteResult(200, true, body)
                : new CompleteResult(409, true, body); // ORDER_ALREADY_EXISTS 返回原订单
    }

    /** complete 响应（§5.1）：权威状态 + order 对象与 permalink_url。 */
    private Map<String, Object> completeBody(CheckoutSession session, List<CheckoutSessionItem> items,
                                             Order order, String baseUrl) {
        Map<String, Object> body = sessionService.authoritativeState(session, baseUrl);
        Map<String, Object> orderObj = new LinkedHashMap<>();
        orderObj.put("id", order.getOrderNo());
        orderObj.put("orderId", order.getId());
        orderObj.put("checkout_session_id", session.getId());
        // complete 后订单为「待支付」，回 Web 支付页；Web 端以 orderId 定位待支付订单
        orderObj.put("permalink_url", baseUrl + "/pay.html?orderId=" + order.getId());
        body.put("order", orderObj);
        return body;
    }

    private String extractPhone(Map<String, Object> body, CheckoutSession session) {
        if (body != null && body.get("buyer") instanceof Map<?, ?> buyer) {
            Object phone = buyer.get("phone");
            if (phone != null && !String.valueOf(phone).isBlank()) {
                return String.valueOf(phone).trim();
            }
        }
        String fallback = session.getBuyerPhone();
        return fallback == null || fallback.isBlank() ? null : fallback;
    }

    /** shipping_address 只作为本笔订单发货地址记录在订单上，不写入地址簿（T11） */
    private void applyShippingAddress(Order order, Map<String, Object> body) {
        if (body == null || !(body.get("shipping_address") instanceof Map<?, ?> addr)) {
            return;
        }
        Object recipient = addr.get("recipient");
        Object phone = addr.get("phone");
        Object address = addr.get("address");
        if (recipient != null) {
            order.setReceiverName(String.valueOf(recipient).trim());
        }
        if (phone != null) {
            order.setReceiverPhone(String.valueOf(phone).trim());
        }
        if (address != null) {
            order.setReceiverDetail(String.valueOf(address).trim());
        }
    }

    private String nextOrderNo() {
        String candidate = rawOrderNo();
        if (orderRepository.findByOrderNo(candidate).isPresent()) {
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
}
