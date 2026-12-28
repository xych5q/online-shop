package com.group1.onlineshop.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * Agent+ 阶段 4 商家智能体（J5-2）接口请求 / 响应 DTO（设计文档 6.1）。
 *
 * <p>请求：{@code session_id}（必填）、{@code question}（必填）、{@code context}（可选，
 * 含 {@code product_id} 与 {@code history}）；响应：{@code answer}（必填）、{@code products}（可选，无关联返空数组）。
 */
public final class AgentChatDtos {

    private AgentChatDtos() {
    }

    /** 请求体。 */
    public record ChatRequest(
            String session_id,
            String question,
            ChatContext context
    ) {
    }

    /** {@code context}：{@code product_id} 与 {@code history}（多轮对话由平台传入）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChatContext(
            @JsonProperty("product_id") String productId,
            @JsonProperty("history") List<ChatMessage> history
    ) {
    }

    /** {@code history[]} 单条消息。 */
    public record ChatMessage(
            String role,
            String content
    ) {
    }

    /** 响应体：{@code answer} 必填，{@code products} 无关联时返回空数组（不省略字段）。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChatResponse(
            String answer,
            List<String> products
    ) {
    }
}
