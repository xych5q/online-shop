package com.group1.onlineshop.agent;

import com.group1.onlineshop.service.AgentFeedService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Agent+ 阶段 1 商品 feed 控制器（迭代 5 · L5-1）。
 *
 * <pre>
 * GET /api/agent/feed?page=1&size=50
 * </pre>
 *
 * <p>鉴权（Bearer）、API-Version 校验由 C5-1 的 {@link AgentAuthInterceptor} 统一处理；
 * 本控制器只校验 page/size 并按设计文档 T3 抛 {@link AgentException} 统一错误对象。
 * 图片公网 URL 由商品图片数据/图片公网前缀（J5-3 提供）决定，不使用发现文档的 base-url。
 */
@RestController
public class AgentFeedController {

    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_SIZE = 50;
    private static final int MAX_SIZE = 100;

    private final AgentFeedService feedService;

    public AgentFeedController(AgentFeedService feedService) {
        this.feedService = feedService;
    }

    @GetMapping("/api/agent/feed")
    public Map<String, Object> feed(@RequestParam(required = false) String page,
                                    @RequestParam(required = false) String size) {
        int pageNo = parsePage(page);
        int pageSize = parseSize(size);
        return feedService.feed(pageNo, pageSize);
    }

    /** page 默认 1；非整数、<1 返回 400 INVALID_PARAMS（param=$.page） */
    private int parsePage(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_PAGE;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw AgentException.invalidParams("page 必须为大于等于 1 的整数", "$.page");
        }
        if (value < 1) {
            throw AgentException.invalidParams("page 必须为大于等于 1 的整数", "$.page");
        }
        return value;
    }

    /** size 默认 50，上限 100；非整数、<1、>100 返回 400 INVALID_PARAMS（param=$.size） */
    private int parseSize(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_SIZE;
        }
        int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw AgentException.invalidParams("size 必须为 1~100 的整数", "$.size");
        }
        if (value < 1 || value > MAX_SIZE) {
            throw AgentException.invalidParams("size 必须为 1~100 的整数", "$.size");
        }
        return value;
    }
}
