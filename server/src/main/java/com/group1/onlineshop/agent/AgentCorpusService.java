package com.group1.onlineshop.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Agent+ 阶段 4（J5-2）语料加载与检索。
 *
 * <p>启动时扫描 classpath {@code agent-corpus/*.json}，把三类语料（定制 / 售后 / 规格）
 * 装入内存；{@link AgentChatService} 据此做关键词检索，命中后作为 DeepSeek 的上下文注入，
 * 保证回答真实、不编造商品没有的规格或承诺。
 *
 * <p>语料由董嘉润（D5-3：定制、售后）与林初俊（L5-4：规格细节）提供，文件放到
 * {@code src/main/resources/agent-corpus/} 下即可自动加载，无需改代码。
 */
@Component
public class AgentCorpusService {

    private static final Logger log = LoggerFactory.getLogger(AgentCorpusService.class);
    private static final String CORPUS_LOCATION = "classpath:agent-corpus/*.json";

    private final ObjectMapper objectMapper;
    private final List<AgentCorpus.CorpusEntry> entries = new ArrayList<>();

    public AgentCorpusService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void load() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources(CORPUS_LOCATION);
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    AgentCorpus.CorpusFile file = objectMapper.readValue(in,
                            new TypeReference<AgentCorpus.CorpusFile>() {
                            });
                    if (file != null && file.entries() != null) {
                        entries.addAll(file.entries());
                    }
                }
            }
            log.info("Agent 语料加载完成：共 {} 条", entries.size());
        } catch (IOException e) {
            log.warn("Agent 语料加载失败（{}），将以空语料运行", e.getMessage());
        }
    }

    /**
     * 关键词检索：按 category + keywords 匹配 question，返回命中的语料（可多条）。
     * 无命中返回空列表，由调用方决定是否提示「无法确认」。
     */
    public List<AgentCorpus.CorpusEntry> search(String question) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        String q = question.toLowerCase(Locale.ROOT);
        List<AgentCorpus.CorpusEntry> matched = new ArrayList<>();
        for (AgentCorpus.CorpusEntry entry : entries) {
            for (String keyword : entry.keywords()) {
                if (keyword != null && q.contains(keyword.toLowerCase(Locale.ROOT))) {
                    matched.add(entry);
                    break;
                }
            }
        }
        return matched;
    }

    public int size() {
        return entries.size();
    }
}
