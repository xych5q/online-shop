package com.group1.onlineshop.agent;

import com.group1.onlineshop.agent.AgentChatDtos.ChatRequest;
import com.group1.onlineshop.agent.AgentChatDtos.ChatResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent+ 阶段 4 商家智能体接口（J5-2）：ACP 协议 {@code POST /api/agent/chat}。
 *
 * <p>鉴权、API-Version 由横切中间件统一处理（路径 {@code /api/agent/**} 已在
 * {@link AgentWebConfig} 注册）；POST 幂等键校验由 {@link AgentIdempotencyFilter} 处理。
 * 本控制器只做协议映射，不重复实现横切。
 */
@RestController
public class AgentChatController {

    private final AgentChatService chatService;

    public AgentChatController(AgentChatService chatService) {
        this.chatService = chatService;
    }

    /** 商家智能体深度答疑：POST /api/agent/chat。 */
    @PostMapping(value = "/api/agent/chat", produces = MediaType.APPLICATION_JSON_VALUE)
    public ChatResponse chat(@RequestBody(required = false) ChatRequest request) {
        return chatService.chat(request);
    }
}
