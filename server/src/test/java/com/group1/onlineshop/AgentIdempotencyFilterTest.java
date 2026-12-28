package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.agent.AgentIdempotencyFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * C5-1 商户级幂等缓存（T5）单元测试：2xx 重放、同键不同体 409、非 2xx 不缓存。
 */
class AgentIdempotencyFilterTest {

    private static final String KEY = "test-agent-key";
    private static final String VERSION = "2026-11-19";

    private final AgentIdempotencyFilter filter =
            new AgentIdempotencyFilter(KEY, VERSION, new ObjectMapper());

    private MockHttpServletRequest request(String body, String idempotencyKey) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/carts");
        req.addHeader("Authorization", "Bearer " + KEY);
        req.addHeader("API-Version", VERSION);
        req.addHeader("Idempotency-Key", idempotencyKey);
        req.setContentType("application/json");
        req.setContent(body.getBytes(StandardCharsets.UTF_8));
        return req;
    }

    private FilterChain chain(AtomicInteger calls, int status, String body) {
        return (req, resp) -> {
            calls.incrementAndGet();
            HttpServletResponse httpResp = (HttpServletResponse) resp;
            httpResp.setStatus(status);
            httpResp.setContentType("application/json");
            httpResp.getWriter().write(body);
        };
    }

    @Test
    @DisplayName("同键同体命中缓存重放，响应头 Idempotent-Replayed 为 true")
    void 同键同体重放() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = chain(calls, 201, "{\"id\":\"cart_1\"}");

        MockHttpServletResponse first = new MockHttpServletResponse();
        filter.doFilter(request("{\"line_items\":[]}", "key-1"), first, chain);
        assertEquals(201, first.getStatus());
        assertEquals("{\"id\":\"cart_1\"}", first.getContentAsString());
        assertNull(first.getHeader("Idempotent-Replayed"));

        MockHttpServletResponse replay = new MockHttpServletResponse();
        filter.doFilter(request("{\"line_items\":[]}", "key-1"), replay, chain);
        assertEquals(201, replay.getStatus());
        assertEquals("{\"id\":\"cart_1\"}", replay.getContentAsString());
        assertEquals("true", replay.getHeader("Idempotent-Replayed"));
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("同键不同体返回 409 request_not_idempotent 且不执行后端")
    void 同键不同体冲突() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = chain(calls, 201, "{\"id\":\"cart_1\"}");

        filter.doFilter(request("{\"line_items\":[]}", "key-2"), new MockHttpServletResponse(), chain);
        MockHttpServletResponse conflict = new MockHttpServletResponse();
        filter.doFilter(request("{\"line_items\":[{\"id\":\"P-1\"}]}", "key-2"), conflict, chain);

        assertEquals(409, conflict.getStatus());
        assertEquals("request_not_idempotent",
                new ObjectMapper().readTree(conflict.getContentAsString()).get("code").asText());
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("非 2xx 响应不缓存，同键可重试")
    void 非2xx不缓存() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = chain(calls, 409, "{\"code\":\"STOCK_NOT_ENOUGH\"}");

        MockHttpServletResponse first = new MockHttpServletResponse();
        filter.doFilter(request("{\"line_items\":[]}", "key-3"), first, chain);
        assertEquals(409, first.getStatus());

        MockHttpServletResponse retry = new MockHttpServletResponse();
        filter.doFilter(request("{\"line_items\":[]}", "key-3"), retry, chain);
        assertEquals(409, retry.getStatus());
        assertNull(retry.getHeader("Idempotent-Replayed"));
        assertEquals(2, calls.get());
    }
}
