package com.group1.onlineshop.exception;

/**
 * ACP 协议错误对象异常（迭代 5 · Agent+ 阶段 3）。
 *
 * <p>统一错误对象 {@code { "type": "...", "code": "...", "message": "...", "param": "..." }}，
 * 由专门的 ACP 异常处理器转成对应 HTTP 状态，不动 Web 端 {@link GlobalExceptionHandler}。
 * 错误码表见设计文档 §7。
 */
public class AgentException extends RuntimeException {

    private final int status;
    private final String type;
    private final String code;
    private final String param;

    public AgentException(int status, String type, String code, String message, String param) {
        super(message);
        this.status = status;
        this.type = type;
        this.code = code;
        this.param = param;
    }

    public int status() {
        return status;
    }

    public String type() {
        return type;
    }

    public String code() {
        return code;
    }

    public String param() {
        return param;
    }

    /** 参数非法（400 INVALID_PARAMS），param 指向具体字段 */
    public static AgentException invalidParams(String message, String param) {
        return new AgentException(400, "invalid_request", "INVALID_PARAMS", message, param);
    }
}
