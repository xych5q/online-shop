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

    public HttpStatus getStatus() {
        return status;
    }

    public AgentErrorResponse toResponse() {
        return AgentErrorResponse.of(type, code, getMessage(), param);
    }
}
