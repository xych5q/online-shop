package com.group1.onlineshop.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.agent.AgentChatDtos.ChatRequest;
import com.group1.onlineshop.agent.AgentChatDtos.ChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent+ 阶段 4 商家智能体（J5-2）服务。
 *
 * <p>流程：参数校验（T15）→ 语料检索 → 调用 DeepSeek（国产大模型，硬要求）→ 组装回答。
 * 服务端<b>无状态</b>（T16）：不持久化历史，多轮由平台把历史放进 {@code context.history} 传入。
 *
 * <p>口径（设计文档 6.2 + 附录 B）：
 * <ul>
 *   <li>{@code session_id}、{@code question} 必填，缺返 {@code 400 INVALID_PARAMS}（T15）；</li>
 *   <li>{@code products} 无关联商品时返回空数组 {@code []}，不省略字段（T15）；</li>
 *   <li>必须实际接入国产大模型（DeepSeek），纯规则/检索不能通过验收；</li>
 *   <li>模型与降级（T14）：单次调用超时 ≤10 秒，超时或不可用返回「暂时无法回答，请稍后重试」明确提示，
 *       不用规则模板拼答案冒充模型回答；降级回答不作验收证据；</li>
 *   <li>资料没写的内容，明确说明无法确认，不编造规格或承诺。</li>
 * </ul>
 */
@Service
public class AgentChatService {

    private static final Logger log = LoggerFactory.getLogger(AgentChatService.class);
    private static final String UNAVAILABLE = "暂时无法回答，请稍后重试";

    private final AgentCorpusService corpusService;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final Duration timeout;
    private final HttpClient httpClient;

    public AgentChatService(AgentCorpusService corpusService,
                            ObjectMapper objectMapper,
                            @Value("${app.agent.deepseek-api-key:}") String apiKey,
                            @Value("${app.agent.deepseek-base-url:https://api.deepseek.com}") String baseUrl,
                            @Value("${app.agent.deepseek-model:deepseek-chat}") String model,
                            @Value("${app.agent.deepseek-timeout-seconds:10}") int timeoutSeconds) {
        this.corpusService = corpusService;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.model = model;
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .build();
    }

    /** 处理 chat 请求。 */
    public ChatResponse chat(ChatRequest request) {
        if (request == null || request.session_id() == null || request.session_id().isBlank()) {
            throw AgentException.invalidParams("session_id 缺失", "$.session_id");
        }
        if (request.question() == null || request.question().isBlank()) {
            throw AgentException.invalidParams("question 缺失", "$.question");
        }

        // 语料检索：命中则作为 DeepSeek 上下文注入
        List<AgentCorpus.CorpusEntry> corpus = corpusService.search(request.question());
        List<String> products = new ArrayList<>();
        for (AgentCorpus.CorpusEntry entry : corpus) {
            if (entry.products() != null) {
                for (String p : entry.products()) {
                    if (!products.contains(p)) {
                        products.add(p);
                    }
                }
            }
        }

        // 调用 DeepSeek
        String answer = callDeepSeek(request, corpus);
        return new ChatResponse(answer, products);
    }

    /** 调用 DeepSeek；失败 / 超时返回明确降级提示（T14）。 */
    private String callDeepSeek(ChatRequest request, List<AgentCorpus.CorpusEntry> corpus) {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("DEEPSEEK_API_KEY 未配置，无法调用大模型");
            return UNAVAILABLE;
        }
        try {
            String systemPrompt = buildSystemPrompt(corpus);
            String userPrompt = request.question();

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            List<Map<String, String>> messages = new ArrayList<>();
            messages.add(Map.of("role", "system", "content", systemPrompt));
            messages.add(Map.of("role", "user", "content", userPrompt));
            body.put("messages", messages);
            body.put("stream", false);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(httpRequest,
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("DeepSeek 返回非 200：{}", response.statusCode());
                return UNAVAILABLE;
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode choices = root.path("choices");
            if (choices.isArray() && !choices.isEmpty()) {
                JsonNode content = choices.get(0).path("message").path("content");
                if (!content.isMissingNode()) {
                    String answer = content.asText().trim();
                    if (!answer.isBlank()) {
                        return answer;
                    }
                }
            }
            return UNAVAILABLE;
        } catch (Exception e) {
            log.warn("DeepSeek 调用失败：{}", e.getMessage());
            return UNAVAILABLE;
        }
    }

    /** 构造 system prompt：把命中的语料作为背景知识注入，要求不编造。 */
    private String buildSystemPrompt(List<AgentCorpus.CorpusEntry> corpus) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是「第1组·商城」的商家智能体，负责回答顾客关于商品的深度咨询（定制、售后、规格细节）。");
        sb.append("请基于以下已知资料如实回答，只回答资料中明确的内容；");
        sb.append("资料中没有的信息，请明确说明「无法确认」，不得编造规格、价格或承诺。\n");
        if (corpus.isEmpty()) {
            sb.append("（本次未检索到与问题直接相关的内部资料）\n");
        } else {
            sb.append("已知资料：\n");
            for (AgentCorpus.CorpusEntry entry : corpus) {
                sb.append("- 问：").append(entry.question()).append("\n");
                sb.append("  答：").append(entry.answer()).append("\n");
            }
        }
        return sb.toString();
    }
}
