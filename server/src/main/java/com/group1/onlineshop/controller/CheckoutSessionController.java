package com.group1.onlineshop.controller;

import com.group1.onlineshop.agent.AgentException;
import com.group1.onlineshop.exception.StockNotEnoughException;
import com.group1.onlineshop.service.CheckoutCompletionService;
import com.group1.onlineshop.service.CheckoutSessionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * ACP 结算会话控制器（迭代 5 · Agent+ 阶段 3，王振涛 W5-1/W5-2/W5-3）。
 *
 * <pre>
 * POST /checkout_sessions                     创建结算会话（T10 锁价）
 * POST /checkout_sessions/{id}                更新（全量替换 line_items）
 * GET  /checkout_sessions/{id}                检索权威状态
 * POST /checkout_sessions/{id}/complete       完成下单（W5-2）
 * POST /checkout_sessions/{id}/cancel         取消（W5-3）
 * </pre>
 *
 * <p>鉴权（Bearer）、API-Version、Idempotency-Key、商户级幂等缓存与
 * {@code Idempotent-Replayed} 头为陈星宇 C5-1 横切中间件职责，本控制器不重复实现。
 * 错误对象由 C5-1 的 {@link com.group1.onlineshop.agent.AgentExceptionHandler} 按 ACP 协议输出，
 * 本控制器只在事务边界外把 L5-3 的 {@link StockNotEnoughException} 映射为 {@link AgentException}。
 */
@RestController
@RequiredArgsConstructor
public class CheckoutSessionController {

    private final CheckoutSessionService sessionService;
    private final CheckoutCompletionService completionService;

    /** 公网 Base URL；留空时从请求 Host 推导（隧道地址变更后无需改代码） */
    @Value("${agent.base-url:}")
    private String configuredBaseUrl;

    @PostMapping("/checkout_sessions")
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body,
                                      HttpServletRequest request) {
        return sessionService.create(body, baseUrl(request));
    }

    @PostMapping("/checkout_sessions/{id}")
    public Map<String, Object> update(@PathVariable String id,
                                      @RequestBody(required = false) Map<String, Object> body,
                                      HttpServletRequest request) {
        return sessionService.update(id, body, baseUrl(request));
    }

    @GetMapping("/checkout_sessions/{id}")
    public Map<String, Object> get(@PathVariable String id, HttpServletRequest request) {
        return sessionService.get(id, baseUrl(request));
    }

    /** 完成下单（W5-2）：同 key 重放 200 + Idempotent-Replayed，换 key 409 ORDER_ALREADY_EXISTS 带原订单。 */
    @PostMapping("/checkout_sessions/{id}/complete")
    public ResponseEntity<Map<String, Object>> complete(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request) {
        CheckoutCompletionService.CompleteResult result;
        try {
            result = completionService.complete(id, body, idempotencyKey, baseUrl(request));
        } catch (StockNotEnoughException e) {
            // L5-3 原子扣减异常在事务边界外映射成 ACP 错误对象（契约 §3），不动全局异常处理器
            throw mapStockException(e);
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(result.status());
        if (result.replayed()) {
            builder.header("Idempotent-Replayed", "true");
        }
        return builder.body(result.body());
    }

    /** 取消会话（W5-3）：仅 in_progress 可取消，已终态 405 SESSION_NOT_CANCELABLE。 */
    @PostMapping("/checkout_sessions/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable String id, HttpServletRequest request) {
        return completionService.cancel(id, baseUrl(request));
    }

    /** L5-3 库存直扣失败 → ACP 404 PRODUCT_NOT_FOUND / 409 STOCK_NOT_ENOUGH，param 指向原始 line_items 下标。 */
    private AgentException mapStockException(StockNotEnoughException e) {
        boolean productNotFound = StockNotEnoughException.CODE_PRODUCT_NOT_FOUND.equals(e.getCode());
        String param = "$.line_items[" + e.getLineIndex() + "]." + (productNotFound ? "id" : "quantity");
        return productNotFound
                ? AgentException.notFound(e.getCode(), e.getMessage(), param)
                : AgentException.stockNotEnough(e.getMessage(), param);
    }

    private String baseUrl(HttpServletRequest request) {
        if (configuredBaseUrl != null && !configuredBaseUrl.isBlank()) {
            return configuredBaseUrl.replaceAll("/+$", "");
        }
        String proto = request.getHeader("X-Forwarded-Proto");
        if (proto == null || proto.isBlank()) {
            proto = request.getScheme();
        }
        String host = request.getHeader("X-Forwarded-Host");
        if (host == null || host.isBlank()) {
            host = request.getServerName();
            int port = request.getServerPort();
            if (port != 80 && port != 443) {
                host = host + ":" + port;
            }
        }
        return proto + "://" + host;
    }
}
