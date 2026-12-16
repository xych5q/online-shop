package com.group1.onlineshop.controller;

import com.group1.onlineshop.service.AfterSaleService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 售后控制器·商家侧（迭代 4 · D4-2，SRS FR-S12）。
 *
 * <pre>
 * GET  /api/seller/aftersales?page=&status=     售后申请列表（每页 10、申请时间倒序）
 * POST /api/seller/aftersales/{id}/accept        受理登记（状态仍为待处理）
 * POST /api/seller/aftersales/{id}/result        录入处理结果（RETURN/REFUND/EXCHANGE）
 * POST /api/seller/aftersales/{id}/reject        驳回（必须填写原因）
 * </pre>
 */
@RestController
@RequiredArgsConstructor
public class SellerAfterSaleController {

    private final AfterSaleService afterSaleService;

    @GetMapping("/api/seller/aftersales")
    public Map<String, Object> list(HttpServletRequest request,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(required = false) String status) {
        return afterSaleService.sellerList(token(request), page, status);
    }

    @PostMapping("/api/seller/aftersales/{id}/accept")
    public Map<String, Object> accept(HttpServletRequest request, @PathVariable long id) {
        return afterSaleService.accept(token(request), id);
    }

    @PostMapping("/api/seller/aftersales/{id}/result")
    public Map<String, Object> result(HttpServletRequest request, @PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return afterSaleService.recordResult(token(request), id, body);
    }

    @PostMapping("/api/seller/aftersales/{id}/reject")
    public Map<String, Object> reject(HttpServletRequest request, @PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return afterSaleService.reject(token(request), id, body);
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
