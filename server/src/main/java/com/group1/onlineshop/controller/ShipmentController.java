package com.group1.onlineshop.controller;

import com.group1.onlineshop.application.ShipmentQueryService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 物流查询控制器（迭代 4 · L4-2，买家侧）。
 *
 * <pre>
 * GET /api/orders/{orderId}/shipment   买家查自己订单的物流；未发货返回「待发货」视图
 * </pre>
 *
 * <p>确认收货端点归订单域 W4-4（{@code POST /api/orders/{id}/confirm-receipt}），
 * 本控制器不重复定义。
 */
@RestController
@RequiredArgsConstructor
public class ShipmentController {

    private final ShipmentQueryService shipmentQueryService;

    /** 买家查物流：校验订单归属；已签收后轨迹保留可查（FR-L5）。 */
    @GetMapping("/api/orders/{orderId}/shipment")
    public Map<String, Object> buyerView(HttpServletRequest request, @PathVariable long orderId) {
        return shipmentQueryService.buyerView(token(request), orderId);
    }

    private String token(HttpServletRequest request) {
        String t = request.getHeader("X-Token");
        if (t == null || t.isBlank()) {
            String auth = request.getHeader("Authorization");
            if (auth != null && auth.length() > 7 && auth.substring(0, 7).equalsIgnoreCase("Bearer ")) {
                t = auth.substring(7);
            }
        }
        return t == null ? "" : t.trim();
    }
}
