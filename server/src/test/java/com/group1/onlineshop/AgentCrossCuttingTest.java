package com.group1.onlineshop;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * C5-1 横切中间件回归：发现文档、Bearer 鉴权、API-Version、POST 幂等键。
 *
 * <p>同时验证原有 Web 端返回格式 {"error": "..."} 未被改动。
 */
@WebMvcTest(controllers = com.group1.onlineshop.agent.AgentDiscoveryController.class)
@TestPropertySource(properties = "app.agent.api-key=test-agent-key")
class AgentCrossCuttingTest {

    private static final String KEY = "test-agent-key";
    private static final String VERSION = "2026-11-19";

    @Autowired
    private MockMvc mvc;

    @Test
    @DisplayName("发现文档符合 T1，只声明接入闭环三接口")
    void 发现文档正确() throws Exception {
        mvc.perform(get("/.well-known/acp.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.protocol.name").value("acp"))
                .andExpect(jsonPath("$.protocol.supported_versions[0]").value(VERSION))
                .andExpect(jsonPath("$.transports[0]").value("rest"))
                .andExpect(jsonPath("$.capabilities.services.length()").value(3))
                .andExpect(jsonPath("$.endpoints.product_feed").exists())
                .andExpect(jsonPath("$.endpoints.carts").exists())
                .andExpect(jsonPath("$.endpoints.checkout_sessions").exists())
                .andExpect(jsonPath("$.endpoints.chat").doesNotExist())
                .andExpect(jsonPath("$.agent_url").doesNotExist());
    }

    @Test
    @DisplayName("缺少 Bearer token 返回 401 UNAUTHORIZED")
    void 鉴权失败() throws Exception {
        mvc.perform(get("/api/agent/feed").header("API-Version", VERSION))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("invalid_request"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.param").value("$.headers.Authorization"));
    }

    @Test
    @DisplayName("API-Version 缺失或不匹配返回 400 INVALID_PARAMS")
    void 版本校验失败() throws Exception {
        mvc.perform(get("/api/agent/feed")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", "2020-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("invalid_request"))
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.headers.API-Version"));
    }

    @Test
    @DisplayName("POST 缺少 Idempotency-Key 返回 400 INVALID_PARAMS")
    void 幂等键校验失败() throws Exception {
        mvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .contentType("application/json")
                        .content("{\"line_items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.headers.Idempotency-Key"));
    }

    @Test
    @DisplayName("原有 Web 端 404 仍返回 error 字段")
    void 原有错误格式未受影响() throws Exception {
        mvc.perform(get("/api/not-exists-web-endpoint"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").exists());
    }
}
