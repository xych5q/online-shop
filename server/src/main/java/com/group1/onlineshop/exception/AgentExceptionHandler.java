package com.group1.onlineshop.exception;

import com.group1.onlineshop.controller.CheckoutSessionController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ACP 协议异常处理器（迭代 5 · Agent+ 阶段 3，王振涛 W5-1/W5-2）。
 *
 * <p>仅作用于 {@link CheckoutSessionController}（以及后续 agent 控制器），
 * 输出统一错误对象 {@code {type, code, message, param}}；不动 Web 端
 * {@link GlobalExceptionHandler}，保证迭代 1–4 的 {@code {"error": "..."}} 口径不变。
 */
@RestControllerAdvice(assignableTypes = CheckoutSessionController.class)
public class AgentExceptionHandler {

    @ExceptionHandler(AgentException.class)
    public ResponseEntity<Map<String, Object>> handleAgent(AgentException e) {
        return ResponseEntity.status(e.status()).body(error(e.type(), e.code(), e.getMessage(), e.param()));
    }

    /** L5-3 抛出的库存异常 → ACP 409 STOCK_NOT_ENOUGH / 404 PRODUCT_NOT_FOUND */
    @ExceptionHandler(StockNotEnoughException.class)
    public ResponseEntity<Map<String, Object>> handleStock(StockNotEnoughException e) {
        String param = StockNotEnoughException.CODE_PRODUCT_NOT_FOUND.equals(e.getCode())
                ? "$.line_items[" + e.getLineIndex() + "].id"
                : "$.line_items[" + e.getLineIndex() + "].quantity";
        return ResponseEntity.status(e.getStatus())
                .body(error("invalid_request", e.getCode(), e.getMessage(), param));
    }

    private Map<String, Object> error(String type, String code, String message, String param) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("code", code);
        body.put("message", message);
        body.put("param", param);
        return body;
    }
}
