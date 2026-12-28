package com.group1.onlineshop;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Agent+ 阶段 4 商家智能体（J5-2）接口测试。
 *
 * <p>覆盖参数校验（T15）与无 key 降级（T14）。DeepSeek 真实调用需环境变量
 * {@code DEEPSEEK_API_KEY}，单测不依赖真实 key：未配 key 时验证返回明确的
 * 「暂时无法回答」降级提示；{@code products} 反映语料检索命中的关联商品
 * （不省略字段），与模型是否可用无关。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.agent.api-key=test-agent-key",
        "app.agent.deepseek-api-key="
})
class AgentChatApiTest {

    private static final String KEY = "test-agent-key";
    private static final String VERSION = "2026-11-19";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("缺少 session_id 返回 400 INVALID_PARAMS")
    void 缺session_id() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", "ik-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"这个杯子能刻字吗？\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.session_id"));
    }

    @Test
    @DisplayName("缺少 question 返回 400 INVALID_PARAMS")
    void 缺question() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", "ik-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"s-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.question"));
    }

    @Test
    @DisplayName("未配置 DeepSeek key 时返回降级提示，products 反映检索命中的关联商品")
    void 无key降级() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", "ik-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"s-1\",\"question\":\"这个杯子能刻字吗？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("暂时无法回答，请稍后重试"))
                .andExpect(jsonPath("$.products").isArray())
                .andExpect(jsonPath("$.products").isNotEmpty())
                .andExpect(jsonPath("$.products").value(org.hamcrest.Matchers.hasItem("P-10")));
    }
}
