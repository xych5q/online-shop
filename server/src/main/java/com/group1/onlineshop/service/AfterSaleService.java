package com.group1.onlineshop.service;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.aggregate.AfterSale;
import com.group1.onlineshop.domain.port.InventoryPort;
import com.group1.onlineshop.domain.port.PaymentPort;
import com.group1.onlineshop.domain.repository.AfterSaleRepository;
import com.group1.onlineshop.domain.valueobject.AfterSaleForm;
import com.group1.onlineshop.domain.valueobject.AfterSaleResultType;
import com.group1.onlineshop.domain.valueobject.AfterSaleStatus;
import com.group1.onlineshop.domain.valueobject.AfterSaleWindow;
import com.group1.onlineshop.domain.valueobject.MemberLevel;
import com.group1.onlineshop.domain.valueobject.Money;
import com.group1.onlineshop.domain.valueobject.PaymentMethod;
import com.group1.onlineshop.domain.valueobject.PaymentRecord;
import com.group1.onlineshop.domain.valueobject.RefundAmount;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.Seller;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderAuditLogRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 售后应用服务（迭代 4 · D4-2，SRS FR-A1~A6）。
 *
 * <p>售后单独立于订单状态机：申请、受理与结果录入都不修改订单状态；退货只回补库存，
 * 不触发商品自动重新上架；退款按订单项实付金额原路部分退回，运费不参与退款。
 */
@Service
@RequiredArgsConstructor
public class AfterSaleService {

    private static final int PAGE_SIZE = 10;
    private static final DateTimeFormatter AFTER_SALE_NO_FMT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final AfterSaleRepository afterSaleRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final ProductRepository productRepository;
    private final BuyerRepository buyerRepository;
    private final OrderAuditLogRepository orderAuditLogRepository;
    private final BuyerService buyerService;
    private final SellerService sellerService;
    private final OrderQueryService orderQueryService;
    private final PaymentPort paymentPort;
    private final InventoryPort inventoryPort;

    // ---------------------------------------------------------------- 买家侧

    /** 我的售后申请：按申请时间倒序，每页 10 条；返回会员等级供前端展示售后期限。 */
    @Transactional(readOnly = true)
    public Map<String, Object> myAfterSales(String token, int page) {
        Buyer buyer = buyerService.requireAuth(token);
        List<AfterSale> all = afterSaleRepository.findByBuyerIdOrderByCreatedAtDesc(buyer.getId());
        int cur = clampPage(page, all.size());
        List<AfterSale> slice = slice(all, cur);
        Map<String, Object> payload = pagePayload(slice, all.size(), cur);
        MemberLevel level = MemberLevel.fromTotalSpent(
                orderQueryService.sumCompletedSpent(buyer.getId()));
        payload.put("memberLevel", level.level().name());
        return payload;
    }

    /** 提交售后申请：仅交易完成的本人订单项可申请，同一订单项最多两次、一次成功。 */
    @Transactional
    public Map<String, Object> apply(String token, Map<String, Object> body) {
        Buyer buyer = buyerService.requireAuth(token);
        if (body == null) {
            throw new BizException("售后申请内容不能为空");
        }
        Long orderId = toLong(body.get("orderId"));
        Long orderItemId = toLong(body.get("orderItemId"));
        if (orderId == null || orderItemId == null) {
            throw new BizException("订单和订单项不能为空");
        }
        AfterSaleForm form;
        try {
            form = AfterSaleForm.of(text(body.get("title")), text(body.get("description")),
                    stringList(body.get("imageUrls")));
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }

        Order order = requireOrder(orderId);
        if (!order.getBuyerId().equals(buyer.getId())) {
            throw new BizException("无权申请该订单的售后", 403);
        }
        if (order.getStatus() != Order.Status.COMPLETED) {
            throw new BizException("只有交易完成的订单可以申请售后");
        }
        OrderItem item = orderItemRepository.findById(orderItemId)
                .orElseThrow(() -> new BizException("订单项不存在", 404));
        if (!order.getId().equals(item.getOrderId())) {
            throw new BizException("订单项不属于该订单");
        }

        LocalDateTime now = LocalDateTime.now();
        MemberLevel level = MemberLevel.fromTotalSpent(
                orderQueryService.sumCompletedSpent(buyer.getId()));
        AfterSaleWindow window = new AfterSaleWindow(completedAt(order), level);
        if (!window.covers(now)) {
            throw new BizException("已超过售后申请期限");
        }

        List<AfterSale> existing = afterSaleRepository.findByOrderItemId(orderItemId);
        if (existing.stream().anyMatch(a -> a.status() == AfterSaleStatus.PENDING)) {
            throw new BizException("该订单项已有处理中的售后申请，请勿重复提交");
        }
        if (existing.stream().anyMatch(a -> a.status() == AfterSaleStatus.COMPLETED)) {
            throw new BizException("该订单项已完成售后，不能再次申请");
        }
        if (existing.size() >= 2) {
            throw new BizException("该订单项售后申请次数已达上限");
        }

        AfterSale afterSale;
        try {
            afterSale = AfterSale.create(nextAfterSaleNo(now), orderId, orderItemId, buyer.getId(), form, now);
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
        afterSale = afterSaleRepository.save(afterSale);
        Product product = productRepository.findById(item.getProductId()).orElse(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("afterSale", toJson(afterSale, order, item, product, buyer));
        return result;
    }

    /** 撤回申请：仅本人、待处理且商家尚未受理的申请可撤回；撤回即删除申请记录。 */
    @Transactional
    public Map<String, Object> withdraw(String token, long afterSaleId) {
        Buyer buyer = buyerService.requireAuth(token);
        AfterSale afterSale = requireAfterSale(afterSaleId);
        if (!afterSale.buyerId().equals(buyer.getId())) {
            throw new BizException("无权操作该售后申请", 403);
        }
        try {
            afterSale.withdraw();
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
        afterSaleRepository.delete(afterSale);
        return Map.of("ok", true, "afterSaleId", afterSaleId);
    }

    // ---------------------------------------------------------------- 商家侧

    /** 商家售后列表：每页 10 条，可按状态筛选。 */
    @Transactional(readOnly = true)
    public Map<String, Object> sellerList(String token, int page, String status) {
        sellerService.requireAuth(token);
        AfterSaleStatus parsed = parseOptionalStatus(status);
        List<AfterSale> all = parsed == null
                ? afterSaleRepository.findAllOrderByCreatedAtDesc()
                : afterSaleRepository.findByStatusOrderByCreatedAtDesc(parsed);
        int cur = clampPage(page, all.size());
        return pagePayload(slice(all, cur), all.size(), cur);
    }

    /** 商家受理登记：只记录已受理，状态保持 PENDING；受理后买家不能撤回。 */
    @Transactional
    public Map<String, Object> accept(String token, long afterSaleId) {
        Seller seller = sellerService.requireAuth(token);
        AfterSale afterSale = requireAfterSale(afterSaleId);
        try {
            afterSale.accept(seller.getUsername(), LocalDateTime.now());
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
        afterSale = afterSaleRepository.save(afterSale);
        return singlePayload(afterSale);
    }

    /** 商家录入处理结果：退货回补库存、退款原路部分退款、换货无库存/资金动作。 */
    @Transactional
    public Map<String, Object> recordResult(String token, long afterSaleId, Map<String, Object> body) {
        Seller seller = sellerService.requireAuth(token);
        AfterSale afterSale = requireAfterSale(afterSaleId);
        if (body == null) {
            throw new BizException("处理结果不能为空");
        }
        AfterSaleResultType type = parseResultType(body.get("resultType") != null
                ? body.get("resultType") : body.get("type"));
        String conclusion = firstText(body.get("result"), body.get("conclusion"),
                body.get("conclusionText"));

        Order order = requireOrder(afterSale.orderId());
        OrderItem item = orderItemRepository.findById(afterSale.orderItemId())
                .orElseThrow(() -> new BizException("订单项不存在", 404));

        Money refundAmount = null;
        if (type == AfterSaleResultType.REFUND) {
            refundAmount = refundAmountFor(order, item);
            if (refundAmount.amount().signum() <= 0) {
                throw new BizException("退款金额必须大于 0");
            }
        }

        try {
            afterSale.recordResult(type, conclusion, seller.getUsername(), LocalDateTime.now());
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }

        if (type == AfterSaleResultType.RETURN) {
            inventoryPort.restoreStockForAfterSale(item.getProductId(), item.getQuantity());
        } else if (type == AfterSaleResultType.REFUND) {
            PaymentPort.RefundResult refund = paymentPort.refundPartial(
                    currentPaymentRecord(order), refundAmount);
            if (!refund.success()) {
                throw new BizException("原路退款失败：" + refund.failureReason());
            }
        }

        afterSale = afterSaleRepository.save(afterSale);
        return singlePayload(afterSale);
    }

    /** 商家驳回：必须填写原因，驳回后可重新提交一次。 */
    @Transactional
    public Map<String, Object> reject(String token, long afterSaleId, Map<String, Object> body) {
        Seller seller = sellerService.requireAuth(token);
        if (body == null) {
            throw new BizException("驳回原因不能为空");
        }
        Object raw = body.get("rejectReason") != null ? body.get("rejectReason") : body.get("reason");
        AfterSale afterSale = requireAfterSale(afterSaleId);
        try {
            afterSale.reject(text(raw), seller.getUsername(), LocalDateTime.now());
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
        afterSale = afterSaleRepository.save(afterSale);
        return singlePayload(afterSale);
    }

    // ---------------------------------------------------------------- 出参组装

    private Map<String, Object> singlePayload(AfterSale afterSale) {
        Order order = orderRepository.findById(afterSale.orderId()).orElse(null);
        OrderItem item = orderItemRepository.findById(afterSale.orderItemId()).orElse(null);
        Product product = item == null ? null
                : productRepository.findById(item.getProductId()).orElse(null);
        Buyer buyer = buyerRepository.findById(afterSale.buyerId()).orElse(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("afterSale", toJson(afterSale, order, item, product, buyer));
        return result;
    }

    private Map<String, Object> pagePayload(List<AfterSale> page, long total, int cur) {
        List<Long> orderIds = page.stream().map(AfterSale::orderId).filter(Objects::nonNull)
                .distinct().toList();
        List<Long> itemIds = page.stream().map(AfterSale::orderItemId).filter(Objects::nonNull)
                .distinct().toList();
        List<Long> buyerIds = page.stream().map(AfterSale::buyerId).filter(Objects::nonNull)
                .distinct().toList();
        Map<Long, Order> orders = orderRepository.findAllById(orderIds).stream()
                .collect(Collectors.toMap(Order::getId, Function.identity()));
        Map<Long, OrderItem> items = orderItemRepository.findAllById(itemIds).stream()
                .collect(Collectors.toMap(OrderItem::getId, Function.identity()));
        Set<Long> productIds = items.values().stream().map(OrderItem::getProductId)
                .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Product> products = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        Map<Long, Buyer> buyers = buyerRepository.findAllById(buyerIds).stream()
                .collect(Collectors.toMap(Buyer::getId, Function.identity()));

        List<Map<String, Object>> rows = new ArrayList<>();
        for (AfterSale afterSale : page) {
            OrderItem item = items.get(afterSale.orderItemId());
            Product product = item == null ? null : products.get(item.getProductId());
            rows.add(toJson(afterSale, orders.get(afterSale.orderId()), item, product,
                    buyers.get(afterSale.buyerId())));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", true);
        payload.put("page", cur);
        payload.put("totalPages", (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE));
        payload.put("pageSize", PAGE_SIZE);
        payload.put("total", total);
        payload.put("items", rows);
        return payload;
    }

    private Map<String, Object> toJson(AfterSale afterSale, Order order, OrderItem item,
                                       Product product, Buyer buyer) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("afterSaleId", afterSale.id());
        row.put("afterSaleNo", afterSale.afterSaleNo());
        row.put("orderId", afterSale.orderId());
        row.put("orderNo", order == null ? null : order.getOrderNo());
        row.put("orderItemId", afterSale.orderItemId());
        row.put("productId", item == null ? null : item.getProductId());
        row.put("productName", product == null ? "" : product.getName());
        row.put("buyerId", afterSale.buyerId());
        row.put("buyerUsername", buyer == null ? "" : buyer.getUsername());
        row.put("title", afterSale.title());
        row.put("description", afterSale.description());
        row.put("imageUrls", afterSale.imageUrls());
        row.put("status", afterSale.status().name());
        row.put("statusLabel", afterSale.status().label());
        row.put("accepted", afterSale.accepted());
        row.put("acceptedAt", afterSale.acceptedAt() == null ? null : afterSale.acceptedAt().toString());
        row.put("acceptedBy", afterSale.acceptedBy());
        row.put("resultType", afterSale.resultType() == null ? null : afterSale.resultType().name());
        row.put("resultTypeLabel", afterSale.resultType() == null ? null : afterSale.resultType().label());
        row.put("result", afterSale.result());
        row.put("rejectReason", afterSale.status() == AfterSaleStatus.REJECTED ? afterSale.result() : null);
        row.put("processedAt", afterSale.processedAt() == null ? null : afterSale.processedAt().toString());
        row.put("processedBy", afterSale.processedBy());
        row.put("createdAt", afterSale.createdAt().toString());
        row.put("updatedAt", afterSale.updatedAt() == null ? null : afterSale.updatedAt().toString());
        return row;
    }

    // ---------------------------------------------------------------- 内部规则

    /** 处理结果退款金额：订单项实付金额，不含运费；无可分摊时返回 0。 */
    private Money refundAmountFor(Order order, OrderItem target) {
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        Set<Long> productIds = items.stream().map(OrderItem::getProductId)
                .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Product> products = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        BigDecimal goodsTotal = BigDecimal.ZERO;
        BigDecimal itemGoods = BigDecimal.ZERO;
        boolean found = false;
        for (OrderItem item : items) {
            Product product = products.get(item.getProductId());
            BigDecimal price = product == null || product.getPrice() == null
                    ? BigDecimal.ZERO : product.getPrice();
            BigDecimal line = price.multiply(BigDecimal.valueOf(item.getQuantity()));
            goodsTotal = goodsTotal.add(line);
            if (item.getId().equals(target.getId())) {
                itemGoods = line;
                found = true;
            }
        }
        if (!found) {
            throw new BizException("订单项不存在", 404);
        }
        BigDecimal total = order.getTotalAmount() == null ? BigDecimal.ZERO : order.getTotalAmount();
        BigDecimal shipping = order.getShippingFee() == null ? BigDecimal.ZERO : order.getShippingFee();
        BigDecimal paidGoods = total.subtract(shipping);
        if (paidGoods.signum() < 0) {
            paidGoods = BigDecimal.ZERO;
        }
        return RefundAmount.forItem(new Money(itemGoods), new Money(goodsTotal),
                new Money(paidGoods)).amount();
    }

    private PaymentRecord currentPaymentRecord(Order order) {
        if (order.getPaymentMethod() == null || order.getPaymentSerialNo() == null
                || order.getPaidAt() == null) {
            throw new BizException("支付记录缺失，无法原路退款");
        }
        try {
            return new PaymentRecord(PaymentMethod.valueOf(order.getPaymentMethod()),
                    order.getPaymentSerialNo(), order.getPaidAt(),
                    new Money(order.getTotalAmount()));
        } catch (IllegalArgumentException e) {
            throw new BizException("支付渠道值非法：" + order.getPaymentMethod());
        }
    }

    /** 交易完成时间优先取审计日志，历史无审计的订单退化用订单创建时间（与订单列表口径一致）。 */
    private LocalDateTime completedAt(Order order) {
        return orderAuditLogRepository.findAllByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .filter(log -> "COMPLETED".equals(log.getToStatus()))
                .map(log -> log.getCreatedAt())
                .findFirst()
                .orElse(order.getCreatedAt());
    }

    private String nextAfterSaleNo(LocalDateTime now) {
        for (int i = 0; i < 5; i++) {
            String no = "AS" + now.format(AFTER_SALE_NO_FMT)
                    + ThreadLocalRandom.current().nextInt(100, 1000);
            if (!afterSaleRepository.existsByAfterSaleNo(no)) {
                return no;
            }
        }
        throw new BizException("售后单号生成失败，请重试");
    }

    private AfterSale requireAfterSale(long id) {
        return afterSaleRepository.findById(id)
                .orElseThrow(() -> new BizException("售后申请不存在", 404));
    }

    private Order requireOrder(long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new BizException("订单不存在", 404));
    }

    private AfterSaleStatus parseOptionalStatus(String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            return AfterSaleStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BizException("非法售后状态筛选值：" + raw);
        }
    }

    private AfterSaleResultType parseResultType(Object raw) {
        if (raw == null || raw.toString().isBlank()) {
            throw new BizException("处理结果类型不能为空");
        }
        try {
            return AfterSaleResultType.valueOf(raw.toString().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BizException("非法处理结果类型：" + raw);
        }
    }

    private int clampPage(int page, long total) {
        int last = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        return Math.min(Math.max(page, 1), last);
    }

    private List<AfterSale> slice(List<AfterSale> all, int page) {
        int from = (page - 1) * PAGE_SIZE;
        if (from >= all.size()) {
            return List.of();
        }
        return all.subList(from, Math.min(from + PAGE_SIZE, all.size()));
    }

    private List<String> stringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (Object value : list) {
            if (value != null && !value.toString().isBlank()) {
                items.add(value.toString());
            }
        }
        return items;
    }

    private String firstText(Object... values) {
        for (Object value : values) {
            if (value != null) {
                return value.toString();
            }
        }
        return null;
    }

    private String text(Object value) {
        return value == null ? null : value.toString();
    }

    private Long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                throw new BizException("非法的数字参数：" + value);
            }
        }
        return null;
    }
}
