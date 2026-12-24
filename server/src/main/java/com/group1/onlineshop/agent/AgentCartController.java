package com.group1.onlineshop.agent;

import com.group1.onlineshop.agent.AgentCartDtos.CartRequest;
import com.group1.onlineshop.agent.AgentCartDtos.CartResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent+ 阶段 2 购物车接口（J5-1）：ACP 协议 {@code /carts} 四端点。
 *
 * <pre>
 * POST /carts                 创建购物车（201）
 * GET  /carts/{id}            检索购物车
 * PUT  /carts/{id}            更新（全量替换 line_items，允许空数组清空）
 * POST /carts/{id}/cancel     取消购物车（返回取消前最终状态）
 * </pre>
 *
 * <p>鉴权、API-Version、POST 幂等键由横切中间件统一处理（见 {@link AgentWebConfig}），
 * 本控制器只做协议映射，不重复实现横切。
 */
@RestController
public class AgentCartController {

    private final AgentCartService cartService;

    public AgentCartController(AgentCartService cartService) {
        this.cartService = cartService;
    }

    /** 创建购物车：POST /carts，返回 201。 */
    @PostMapping(value = "/carts", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CartResponse> create(@RequestBody(required = false) CartRequest request,
                                               HttpServletRequest http) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(cartService.create(request, baseUrl(http)));
    }

    /** 检索购物车：GET /carts/{id}。 */
    @GetMapping(value = "/carts/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public CartResponse get(@PathVariable String id, HttpServletRequest http) {
        return cartService.get(id, baseUrl(http));
    }

    /** 全量替换：PUT /carts/{id}。 */
    @PutMapping(value = "/carts/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public CartResponse replace(@PathVariable String id,
                                @RequestBody(required = false) CartRequest request,
                                HttpServletRequest http) {
        return cartService.replace(id, request, baseUrl(http));
    }

    /** 取消购物车：POST /carts/{id}/cancel，返回取消前最终状态。 */
    @PostMapping(value = "/carts/{id}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    public CartResponse cancel(@PathVariable String id, HttpServletRequest http) {
        return cartService.cancel(id, baseUrl(http));
    }

    /** 与 {@link AgentDiscoveryController} 一致：优先配置的 base-url，否则按 Host / X-Forwarded-Proto 推断。 */
    private String baseUrl(HttpServletRequest request) {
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
