package com.group1.onlineshop.agent;

/**
 * Agent+ 接口统一错误对象。
 *
 * <p>仅用于 Agent+ 接口，不改变原有 Web 端 { "error": "..." } 的返回格式。
 */
public record AgentErrorResponse(
        String type,
        String code,
        String message,
        String param
) {
    public static AgentErrorResponse of(String type, String code, String message, String param) {
        return new AgentErrorResponse(type, code, message, param == null ? "" : param);
    }
}
