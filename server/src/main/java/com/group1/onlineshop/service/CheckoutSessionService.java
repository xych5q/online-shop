package com.group1.onlineshop.service;

import com.group1.onlineshop.domain.port.AgentProductPort;
import com.group1.onlineshop.entity.CheckoutSession;
import com.group1.onlineshop.entity.CheckoutSessionItem;
import com.group1.onlineshop.exception.AgentException;
import com.group1.onlineshop.repository.CheckoutSessionItemRepository;
import com.group1.onlineshop.repository.CheckoutSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 结算会话服务（迭代 5 · Agent+ 阶段 3，王振涛 W5-1/W5-2/W5-3）。
 *
 * <p>本类负责接口层会话状态机 {@code in_progress → completed / canceled} 与权威状态响应；
 * 订单业务 7 状态机在 {@link OrderService}，两层互不混淆（§5.4）。
 *
 * <p><b>锁价（T10）</b>：创建/更新会话时按当时商品价把 {@code unit_price} 写入
 * {@link CheckoutSessionItem}，complete 按锁定价生成订单；商品后续调价不改已有会话。
 * <b>库存（§5.5）</b>：创建/更新会话不碰库存，complete 直扣单一 {@code product.stock}。
 * <b>金额</b>：库内 BigDecimal 元，ACP 响应一律整数「分」，由 {@link #toFen(BigDecimal)} 换算。
 */
@Service
@RequiredArgsConstructor
public class CheckoutSessionService {

    private static final DateTimeFormatter ID_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final AtomicLong SEQ = new AtomicLong();

    private final CheckoutSessionRepository sessionRepository;
    private final CheckoutSessionItemRepository itemRepository;
    private final AgentProductPort agentProductPort;

    /**
     * 创建结算会话（W5-1）。
     *
     * <p>请求体：{@code {buyer?:{id,name,email,phone}, line_items:[{id,quantity}], currency?}}。
     * 逐行解析 feed id → 库内商品、校验在售、按当时价锁价；合并同商品条目；
     * 校验失败一律 400 INVALID_PARAMS（param 指向具体字段），不写库。
     */
    @Transactional
    public Map<String, Object> create(Map<String, Object> body, String baseUrl) {
        return saveNew(body, baseUrl);
    }

    /**
     * 更新结算会话（W5-1，改数量/增删商品，全量替换 line_items）。
     * 仅 in_progress 可更新；按更新时商品价重新锁价；不碰库存。
     */
    @Transactional
    public Map<String, Object> update(String id, Map<String, Object> body, String baseUrl) {
        CheckoutSession session = requireSession(id);
        session.requireInProgress();
        Parsed parsed = parseLineItems(body);
        itemRepository.deleteAll(itemRepository.findAllBySessionIdOrderByIdAsc(id));
        saveItems(id, parsed);
        session.setTotalAmount(parsed.total);
        sessionRepository.save(session);
        return authoritativeState(session, baseUrl);
    }

    /** 检索结算会话权威状态（W5-1）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> get(String id, String baseUrl) {
        return authoritativeState(requireSession(id), baseUrl);
    }

    /** 会话不存在统一 404 SESSION_NOT_FOUND。 */
    public CheckoutSession requireSession(String id) {
        return sessionRepository.findById(id)
                .orElseThrow(() -> new AgentException(404, "invalid_request",
                        "SESSION_NOT_FOUND", "结算会话不存在：" + id, "$.path.id"));
    }

    /** 组装权威状态响应（W5-1/W5-2/W5-3 共用）：line_items / totals / messages / links。 */
    public Map<String, Object> authoritativeState(CheckoutSession session, String baseUrl) {
        List<CheckoutSessionItem> items = itemRepository.findAllBySessionIdOrderByIdAsc(session.getId());
        List<Map<String, Object>> lineItems = new ArrayList<>();
        for (CheckoutSessionItem item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", item.getFeedId());
            row.put("name", item.getProductName());
            row.put("quantity", item.getQuantity());
            row.put("unit_price", toFen(item.getUnitPrice()));
            row.put("line_total", toFen(item.getLineTotal()));
            lineItems.add(row);
        }
        long subtotal = toFen(session.getTotalAmount());
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("id", session.getId());
        resp.put("status", session.getStatus().name().toLowerCase());
        resp.put("currency", session.getCurrency());
        resp.put("line_items", lineItems);
        resp.put("totals", List.of(Map.of("label", "subtotal", "amount", subtotal)));
        resp.put("messages", List.of());
        List<Map<String, Object>> links = new ArrayList<>();
        links.add(Map.of("rel", "self", "href", baseUrl + "/checkout_sessions/" + session.getId()));
        if (session.getStatus() == CheckoutSession.Status.IN_PROGRESS) {
            links.add(Map.of("rel", "complete", "href",
                    baseUrl + "/checkout_sessions/" + session.getId() + "/complete"));
            links.add(Map.of("rel", "cancel", "href",
                    baseUrl + "/checkout_sessions/" + session.getId() + "/cancel"));
        }
        resp.put("links", links);
        return resp;
    }

    // ---------------------------------------------------------------- 私有：写会话与校验

    private Map<String, Object> saveNew(Map<String, Object> body, String baseUrl) {
        Parsed parsed = parseLineItems(body);
        CheckoutSession session = new CheckoutSession();
        session.setId(nextSessionId());
        session.setCurrency("CNY");
        applyBuyer(session, body);
        session.setTotalAmount(parsed.total);
        sessionRepository.save(session);
        saveItems(session.getId(), parsed);
        return authoritativeState(session, baseUrl);
    }

    private void saveItems(String sessionId, Parsed parsed) {
        for (ResolvedLine line : parsed.lines) {
            CheckoutSessionItem item = new CheckoutSessionItem();
            item.setSessionId(sessionId);
            item.setFeedId(line.feedId);
            item.setProductId(line.productSnapshot.productId());
            item.setProductName(line.productSnapshot.name());
            item.setQuantity(line.quantity);
            item.setUnitPrice(line.productSnapshot.price());
            item.setLineTotal(line.productSnapshot.price().multiply(BigDecimal.valueOf(line.quantity)));
            itemRepository.save(item);
        }
    }

    private Parsed parseLineItems(Map<String, Object> body) {
        if (body == null) {
            throw AgentException.invalidParams("请求体不能为空", "$");
        }
        Object raw = body.get("line_items");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw AgentException.invalidParams("line_items 不能为空", "$.line_items");
        }
        // 合并同 feedId 条目，保持首次出现顺序（LinkedHashMap）
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            Object entry = list.get(i);
            if (!(entry instanceof Map<?, ?> map)) {
                throw AgentException.invalidParams("line_items 元素必须是对象", "$.line_items[" + i + "]");
            }
            Object idObj = map.get("id");
            String feedId = idObj == null ? null : String.valueOf(idObj).trim();
            if (feedId.isEmpty()) {
                throw AgentException.invalidParams("商品 id 不能为空", "$.line_items[" + i + "].id");
            }
            Integer qty = toPositiveInt(map.get("quantity"));
            if (qty == null) {
                throw AgentException.invalidParams("quantity 必须为正整数", "$.line_items[" + i + "].quantity");
            }
            merged.merge(feedId, qty, Integer::sum);
        }
        List<ResolvedLine> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        int idx = 0;
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            AgentProductPort.ProductSnapshot snap = agentProductPort.resolve(e.getKey());
            if (!snap.onSale()) {
                throw new AgentException(400, "invalid_request", "INVALID_PARAMS",
                        "商品「" + snap.name() + "」已下架，不可结算", "$.line_items[" + idx + "].id");
            }
            lines.add(new ResolvedLine(e.getKey(), snap, e.getValue()));
            total = total.add(snap.price().multiply(BigDecimal.valueOf(e.getValue())));
            idx++;
        }
        return new Parsed(lines, total);
    }

    private void applyBuyer(CheckoutSession session, Map<String, Object> body) {
        Object raw = body.get("buyer");
        if (!(raw instanceof Map<?, ?> buyer)) {
            return;
        }
        session.setBuyerId(str(buyer.get("id")));
        session.setBuyerName(str(buyer.get("name")));
        session.setBuyerPhone(str(buyer.get("phone")));
    }

    private String str(Object v) {
        return v == null ? null : String.valueOf(v).trim();
    }

    private Integer toPositiveInt(Object v) {
        if (v instanceof Number n) {
            long l = n.longValue();
            if (l > 0 && l <= Integer.MAX_VALUE) {
                return (int) l;
            }
        }
        return null;
    }

    /** 元 → 整数分（四舍五入到分，禁止浮点） */
    public static long toFen(BigDecimal yuan) {
        if (yuan == null) {
            return 0L;
        }
        return yuan.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** 整数分 → 元 */
    public static BigDecimal fromFen(long fen) {
        return BigDecimal.valueOf(fen).movePointLeft(2);
    }

    private String nextSessionId() {
        long seq = SEQ.updateAndGet(v -> v >= 999_999L ? 1L : v + 1L);
        return "cs_" + LocalDateTime.now().format(ID_FMT)
                + String.format(java.util.Locale.ROOT, "%04d", ThreadLocalRandom.current().nextInt(0, 10_000))
                + String.format(java.util.Locale.ROOT, "%06d", seq);
    }

    private record ResolvedLine(String feedId, AgentProductPort.ProductSnapshot productSnapshot, int quantity) {
    }

    private record Parsed(List<ResolvedLine> lines, BigDecimal total) {
    }
}
