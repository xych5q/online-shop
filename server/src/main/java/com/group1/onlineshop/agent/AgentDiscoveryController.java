package com.group1.onlineshop.agent;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发现文档（阶段 1 必做验收项）：GET /.well-known/acp.json。
 *
 * <p>按 T1 只声明接入闭环三接口，不声明 chat 地址；chat 走平台商家接入页 agent_url 登记。
 * 公网地址可由 app.agent.base-url 指定，未配置时按请求 Host 与 X-Forwarded-Proto 推断，
 * 使 cloudflared 隧道地址变化后无需改代码或重新打包。
 */
@RestController
public class AgentDiscoveryController {

    private final String configuredBaseUrl;
    private final String apiVersion;

    public AgentDiscoveryController(
            @Value("${app.agent.base-url:}") String configuredBaseUrl,
            @Value("${app.agent.api-version:2026-11-19}") String apiVersion) {
        this.configuredBaseUrl = configuredBaseUrl;
        this.apiVersion = apiVersion;
    }

    @GetMapping(value = AgentPaths.DISCOVERY, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> discovery(HttpServletRequest request) {
        String base = resolveBaseUrl(request);
        Map<String, Object> protocol = new LinkedHashMap<>();
        protocol.put("name", "acp");
        protocol.put("supported_versions", List.of(apiVersion));

        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("services", List.of("product_feed", "carts", "checkout"));

        Map<String, Object> endpoints = new LinkedHashMap<>();
        endpoints.put("product_feed", base + "/api/agent/feed");
        endpoints.put("carts", base + "/carts");
        endpoints.put("checkout_sessions", base + "/checkout_sessions");

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("name", "第1组·商城");
        doc.put("protocol", protocol);
        doc.put("transports", List.of("rest"));
        doc.put("capabilities", capabilities);
        doc.put("endpoints", endpoints);
        return doc;
    }

    private String resolveBaseUrl(HttpServletRequest request) {
        if (configuredBaseUrl != null && !configuredBaseUrl.isBlank()) {
            return configuredBaseUrl.trim().replaceAll("/+$", "");
        }
        String proto = request.getHeader("X-Forwarded-Proto");
        if (proto == null || proto.isBlank()) {
            proto = request.getScheme();
        }
        String host = request.getHeader("X-Forwarded-Host");
        if (host == null || host.isBlank()) {
            host = request.getHeader("Host");
        }
        if (host == null || host.isBlank()) {
            host = request.getServerName() + ":" + request.getServerPort();
        }
        return proto + "://" + host;
    }
}
