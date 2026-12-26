package com.group1.onlineshop.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.agent.AgentCartDtos.BuyerRef;
import com.group1.onlineshop.agent.AgentCartDtos.CartRequest;
import com.group1.onlineshop.agent.AgentCartDtos.CartResponse;
import com.group1.onlineshop.agent.AgentCartDtos.LineItemRef;
import com.group1.onlineshop.agent.AgentCartDtos.LineItemResponse;
import com.group1.onlineshop.agent.AgentCartDtos.TotalsEntry;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.ProductRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Agent+ 阶段 2 购物车服务（J5-1）。
 *
 * <p>负责 {@code /carts} 四端点的业务逻辑：创建、检索、全量替换、取消。横切的鉴权、
 * API-Version、幂等键校验与统一错误对象已由 {@link AgentAuthInterceptor} /
 * {@link AgentIdempotencyFilter} / {@link AgentExceptionHandler} 完成，本服务只处理 Cart 业务，
 * 不重复实现横切。
 *
 * <p>口径（设计文档 4.1 + 附录 B）：
 * <ul>
 *   <li>Cart 不扣库存、不触发支付、无状态机，价格是估算值；金额一律整数「分」；</li>
 *   <li>{@code buyer} 为 {@code {id,name,email,phone}} 四字段均可选；</li>
 *   <li>整单校验（T2）：任一 line_item 商品不存在 / 已下架 / 库存为 0 / quantity 超库存，
 *       整次创建或更新返回 {@code 400 INVALID_PARAMS}（param 指向 {@code $.line_items[i]}），
 *       原购物车内容不变，不做部分成功；quantity 必须为正整数；</li>
 *   <li>有效期（T8）：24 小时过期，过期访问返 {@code 404 CART_NOT_FOUND}；更新不续期；</li>
 *   <li>{@code PUT} 全量替换，允许空 {@code line_items} 清空购物车；</li>
 *   <li>{@code continue_url}（T6）：必须返回，指向 Web 端购物车页 + cart id；</li>
 *   <li>{@code line_items[].item} 至少带 id/name/unit_amount；{@code totals} 至少含 subtotal 与 total，二者相等。</li>
 * </ul>
 */
@Service
public class AgentCartService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_INSTANT;

    private final AgentCartRepository cartRepository;
    private final ProductRepository productRepository;
    private final ObjectMapper objectMapper;
    private final String configuredBaseUrl;

    public AgentCartService(AgentCartRepository cartRepository,
                            ProductRepository productRepository,
                            ObjectMapper objectMapper,
                            @Value("${app.agent.base-url:}") String configuredBaseUrl) {
        this.cartRepository = cartRepository;
        this.productRepository = productRepository;
        this.objectMapper = objectMapper;
        this.configuredBaseUrl = configuredBaseUrl;
    }

    // ---------------------------------------------------------------- 创建

    /** 创建购物车：返回 201 的 {@link CartResponse}。 */
    @Transactional
    public CartResponse create(CartRequest request, String baseUrl) {
        List<ResolvedLine> lines = validateAndResolve(request == null ? null : request.line_items());
        long subtotal = lines.stream().mapToLong(l -> l.unitAmount() * l.quantity()).sum();

        AgentCart cart = new AgentCart();
        cart.setId("cart_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        cart.setCurrency("CNY");
        cart.setStatus(AgentCart.Status.ACTIVE);
        cart.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusHours(24));
        cart.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        cart.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        cart.setLineItemsJson(writeJson(toLineItemJson(lines)));
        cart.setBuyerJson(writeJson(toBuyerJson(request == null ? null : request.buyer())));
        cartRepository.save(cart);

        return toResponse(cart, lines, subtotal, baseUrl);
    }

    // ---------------------------------------------------------------- 检索

    /** 检索购物车：过期 / 已取消返回 404 CART_NOT_FOUND。 */
    @Transactional(readOnly = true)
    public CartResponse get(String id, String baseUrl) {
        AgentCart cart = loadActive(id);
        List<ResolvedLine> lines = readLines(cart);
        long subtotal = lines.stream().mapToLong(l -> l.unitAmount() * l.quantity()).sum();
        return toResponse(cart, lines, subtotal, baseUrl);
    }

    // ---------------------------------------------------------------- 全量替换

    /** 全量替换 line_items：允许空数组清空；不续期；整单校验失败原车不变。 */
    @Transactional
    public CartResponse replace(String id, CartRequest request, String baseUrl) {
        AgentCart cart = loadActive(id);
        List<ResolvedLine> lines = validateAndResolve(request == null ? null : request.line_items());
        long subtotal = lines.stream().mapToLong(l -> l.unitAmount() * l.quantity()).sum();

        // 更新只改 line_items 与 updatedAt，不改 expiresAt（T8：更新不续期）
        cart.setLineItemsJson(writeJson(toLineItemJson(lines)));
        if (request != null && request.buyer() != null) {
            cart.setBuyerJson(writeJson(toBuyerJson(request.buyer())));
        }
        cart.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        cartRepository.save(cart);

        return toResponse(cart, lines, subtotal, baseUrl);
    }

    // ---------------------------------------------------------------- 取消

    /** 取消购物车：返回取消前的最终状态；之后访问该 id 返回 404。 */
    @Transactional
    public CartResponse cancel(String id, String baseUrl) {
        AgentCart cart = loadActive(id);
        List<ResolvedLine> lines = readLines(cart);
        long subtotal = lines.stream().mapToLong(l -> l.unitAmount() * l.quantity()).sum();

        CartResponse before = toResponse(cart, lines, subtotal, baseUrl);
        cart.setStatus(AgentCart.Status.CANCELED);
        cart.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        cartRepository.save(cart);
        return before;
    }

    // ---------------------------------------------------------------- 内部

    /** 读取有效的购物车；不存在 / 已取消 / 已过期一律 404 CART_NOT_FOUND（T8）。 */
    private AgentCart loadActive(String id) {
        AgentCart cart = cartRepository.findById(id).orElse(null);
        if (cart == null || cart.getStatus() == AgentCart.Status.CANCELED
                || cart.getExpiresAt() == null
                || cart.getExpiresAt().isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            throw AgentException.notFound("CART_NOT_FOUND", "购物车不存在、已取消或已过期", "$.id");
        }
        return cart;
    }

    /**
     * 校验并解析 line_items（T2）：
     * 任一商品不存在 / 已下架 / 库存为 0 / quantity 超库存，或 quantity 非正整数，
     * 整次返回 400 INVALID_PARAMS，param 指向 {@code $.line_items[i]}；不做部分成功。
     */
    private List<ResolvedLine> validateAndResolve(List<LineItemRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return List.of(); // 允许空购物车（创建空车 / PUT 清空）
        }
        List<ResolvedLine> result = new ArrayList<>();
        for (int i = 0; i < refs.size(); i++) {
            LineItemRef ref = refs.get(i);
            String param = "$.line_items[" + i + "]";
            if (ref == null || ref.id() == null || ref.id().isBlank()) {
                throw AgentException.invalidParams("line_items 元素缺少商品 id", param);
            }
            if (ref.quantity() == null || ref.quantity() <= 0) {
                throw AgentException.invalidParams("quantity 必须为正整数", param + ".quantity");
            }

            Long productId = parseProductId(ref.id());
            if (productId == null) {
                throw AgentException.invalidParams("商品 id 非法", param + ".id");
            }
            Product product = productRepository.findById(productId).orElse(null);
            if (product == null) {
                throw AgentException.notFound("PRODUCT_NOT_FOUND", "商品不存在：" + ref.id(), param + ".id");
            }
            if (product.getStatus() != Product.Status.ON_SALE) {
                throw AgentException.invalidParams("商品已下架：" + product.getName(), param);
            }
            int stock = product.getStock() == null ? 0 : product.getStock();
            if (stock <= 0) {
                throw AgentException.stockNotEnough("商品库存为 0：" + product.getName(), param);
            }
            if (ref.quantity() > stock) {
                throw AgentException.stockNotEnough(
                        "商品库存不足：" + product.getName() + "（需 " + ref.quantity() + "，余 " + stock + "）",
                        param + ".quantity");
            }

            long unitAmount = product.getPrice().multiply(java.math.BigDecimal.valueOf(100))
                    .longValueExact();
            result.add(new ResolvedLine(ref.id(), product.getName(), unitAmount, ref.quantity()));
        }
        return result;
    }

    /**
     * 解析协议商品 id：兼容 feed 标准 id「P-1002」与数字 id「1002」（与
     * {@code AgentFeedProductAdapter.parseFeedId} 保持一致）；其余视为非法返回 null。
     */
    private Long parseProductId(String id) {
        if (id == null) {
            return null;
        }
        String raw = id.trim();
        if (raw.startsWith("P-")) {
            raw = raw.substring("P-".length());
        }
        try {
            long value = Long.parseLong(raw);
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private List<LineItemResponse> toResponseLines(List<ResolvedLine> lines) {
        List<LineItemResponse> out = new ArrayList<>();
        for (ResolvedLine line : lines) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", line.id());
            item.put("name", line.name());
            item.put("unit_amount", line.unitAmount());
            out.add(new LineItemResponse("li_" + out.size(), item, line.quantity(),
                    List.of(new TotalsEntry("subtotal", line.unitAmount() * line.quantity()))));
        }
        return out;
    }

    private List<TotalsEntry> toTotals(long subtotal) {
        return List.of(
                new TotalsEntry("subtotal", subtotal),
                new TotalsEntry("total", subtotal));
    }

    private CartResponse toResponse(AgentCart cart, List<ResolvedLine> lines, long subtotal, String baseUrl) {
        Map<String, Object> buyer = readJson(cart.getBuyerJson(), new TypeReference<>() {
        });
        return new CartResponse(
                cart.getId(),
                toResponseLines(lines),
                buyer,
                cart.getCurrency(),
                toTotals(subtotal),
                buildContinueUrl(cart.getId(), baseUrl),
                ISO.format(cart.getExpiresAt().toInstant(ZoneOffset.UTC)));
    }

    private String buildContinueUrl(String cartId, String baseUrl) {
        String base = baseUrl;
        if (base == null || base.isBlank()) {
            base = (configuredBaseUrl == null || configuredBaseUrl.isBlank())
                    ? "" : configuredBaseUrl.trim().replaceAll("/+$", "");
        }
        return base + "/cart.html?cart_id=" + cartId;
    }

    // ---------------------------------------------------------------- JSON 工具

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw AgentException.internal("购物车数据序列化失败");
        }
    }

    private List<Map<String, Object>> toLineItemJson(List<ResolvedLine> lines) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ResolvedLine line : lines) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", line.id());
            item.put("name", line.name());
            item.put("unit_amount", line.unitAmount());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", "li_" + out.size());
            row.put("item", item);
            row.put("quantity", line.quantity());
            out.add(row);
        }
        return out;
    }

    private Map<String, Object> toBuyerJson(BuyerRef buyer) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (buyer != null) {
            if (buyer.id() != null) {
                map.put("id", buyer.id());
            }
            if (buyer.name() != null) {
                map.put("name", buyer.name());
            }
            if (buyer.email() != null) {
                map.put("email", buyer.email());
            }
            if (buyer.phone() != null) {
                map.put("phone", buyer.phone());
            }
        }
        return map;
    }

    private List<ResolvedLine> readLines(AgentCart cart) {
        List<Map<String, Object>> stored = readJson(cart.getLineItemsJson(), new TypeReference<>() {
        });
        if (stored == null) {
            return List.of();
        }
        List<ResolvedLine> lines = new ArrayList<>();
        for (Map<String, Object> row : stored) {
            @SuppressWarnings("unchecked")
            Map<String, Object> item = (Map<String, Object>) row.get("item");
            String id = item == null ? null : (String) item.get("id");
            String name = item == null ? null : (String) item.get("name");
            long unitAmount = item == null ? 0 : ((Number) item.get("unit_amount")).longValue();
            int quantity = ((Number) row.get("quantity")).intValue();
            lines.add(new ResolvedLine(id, name, unitAmount, quantity));
        }
        return lines;
    }

    private <T> T readJson(String json, TypeReference<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw AgentException.internal("购物车数据解析失败");
        }
    }

    /** 已校验并解析出价格的购物车行。 */
    private record ResolvedLine(String id, String name, long unitAmount, int quantity) {
    }
}
