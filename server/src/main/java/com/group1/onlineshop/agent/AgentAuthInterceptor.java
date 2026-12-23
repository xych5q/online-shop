package com.group1.onlineshop.agent;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Agent+ 横切校验：Bearer 鉴权、API-Version 校验、POST 幂等键存在性校验。
 *
 * <p>发现文档 /.well-known/acp.json 不在拦截路径内，保持公开可读。
 */
@Component
public class AgentAuthInterceptor implements HandlerInterceptor {

    private final String apiKey;
    private final String apiVersion;

    public AgentAuthInterceptor(
            @Value("${app.agent.api-key:}") String apiKey,
            @Value("${app.agent.api-version:2026-11-19}") String apiVersion) {
        this.apiKey = apiKey;
        this.apiVersion = apiVersion;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String authorization = request.getHeader("Authorization");
        String expected = "Bearer " + apiKey;
        if (apiKey == null || apiKey.isBlank() || !expected.equals(authorization)) {
            throw AgentException.unauthorized("Bearer token 无效或缺失");
        }

        String version = request.getHeader("API-Version");
        if (!apiVersion.equals(version)) {
            throw AgentException.invalidParams(
                    "API-Version 缺失或不匹配，要求 " + apiVersion, "$.headers.API-Version");
        }

        if ("POST".equalsIgnoreCase(request.getMethod())) {
            String key = request.getHeader("Idempotency-Key");
            if (key == null || key.isBlank() || key.length() > 255) {
                throw AgentException.invalidParams(
                        "Idempotency-Key 缺失或超过 255 字符", "$.headers.Idempotency-Key");
            }
        }
        return true;
    }
}
