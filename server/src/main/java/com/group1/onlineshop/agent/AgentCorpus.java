package com.group1.onlineshop.agent;

import java.util.List;

/**
 * Agent+ 阶段 4 商家智能体（J5-2）深度咨询语料模型。
 *
 * <p>语料分三类（设计文档 6.2）：定制（董嘉润 D5-3 提供）、售后（董嘉润 D5-3 提供）、
 * 规格细节（林初俊 L5-4 提供）。每类至少一条，存为 classpath {@code agent-corpus/*.json}，
 * 由 {@link AgentCorpusService} 在启动时加载，供 {@link AgentChatService} 检索，
 * 避免编造商品实际不符的规格或承诺（资料没写的明确说明无法确认）。
 */
public final class AgentCorpus {

    private AgentCorpus() {
    }

    /** 单条语料。 */
    public record CorpusEntry(
            String id,
            String category,      // customization / after_sale / specification
            List<String> keywords,
            String question,
            String answer,
            List<String> products  // 关联商品 id（无则为空）
    ) {
    }

    /** 一个语料文件的容器。 */
    public record CorpusFile(
            String category,
            List<CorpusEntry> entries
    ) {
    }
}
