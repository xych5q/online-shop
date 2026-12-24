package com.group1.onlineshop.agent;

import org.springframework.http.HttpStatus;

/** Agent+ 接口统一异常，携带 HTTP 状态码与协议错误码。 */
public class AgentException extends RuntimeException {

    private final HttpStatus status;
    private final String type;
    private final String code;
    private final String param;

    public AgentException(HttpStatus status, String type, String code, String message, String param) {
        super(message);
        this.status = status;
        this.type = type;
        this.code = code;
        this.param = param == null ? "" : param;
    }

    public static AgentException unauthorized(String message) {
        return new AgentException(HttpStatus.UNAUTHORIZED, "invalid_request",
                "UNAUTHORIZED", message, "$.headers.Authorization");
    }

    public static AgentException invalidParams(String message, String param) {
        return new AgentException(HttpStatus.BAD_REQUEST, "invalid_request",
                "INVALID_PARAMS", message, param);
    }

    /** 404 资源不存在：code 传 {@code CART_NOT_FOUND} / {@code PRODUCT_NOT_FOUND} / {@code SESSION_NOT_FOUND}。 */
    public static AgentException notFound(String code, String message, String param) {
        return new AgentException(HttpStatus.NOT_FOUND, "invalid_request", code, message, param);
    }

    /** 409 库存不足。 */
    public static AgentException stockNotEnough(String message, String param) {
        return new AgentException(HttpStatus.CONFLICT, "invalid_request",
                "STOCK_NOT_ENOUGH", message, param);
    }

    /** 500 服务器内部错误。 */
    public static AgentException internal(String message) {
        return new AgentException(HttpStatus.INTERNAL_SERVER_ERROR, "processing_error",
                "INTERNAL_ERROR", message, null);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public AgentErrorResponse toResponse() {
        return AgentErrorResponse.of(type, code, getMessage(), param);
    }
}
