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
 * 售后控制器·买家侧（迭代 4 · D4-2，SRS FR-A1~A6）。
 *
 * <pre>
 * GET  /api/aftersales/my?page=     我的售后申请（每页 10、申请时间倒序，附会员等级）
 * POST /api/aftersales              提交售后申请（交易完成订单项，标题/描述/凭证图片）
 * POST /api/aftersales/{id}/withdraw 撤回待处理且尚未受理的申请
 * </pre>
 */
@RestController
@RequiredArgsConstructor
public class AfterSaleController {

    private final AfterSaleService afterSaleService;

    @GetMapping("/api/aftersales/my")
    public Map<String, Object> my(HttpServletRequest request,
                                  @RequestParam(defaultValue = "1") int page) {
        return afterSaleService.myAfterSales(token(request), page);
    }

    @PostMapping("/api/aftersales")
    public Map<String, Object> apply(HttpServletRequest request,
                                     @RequestBody(required = false) Map<String, Object> body) {
        return afterSaleService.apply(token(request), body);
    }

    @PostMapping("/api/aftersales/{id}/withdraw")
    public Map<String, Object> withdraw(HttpServletRequest request, @PathVariable long id) {
        return afterSaleService.withdraw(token(request), id);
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
