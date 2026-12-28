package com.group1.onlineshop.controller;

import com.group1.onlineshop.service.BuyerService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 买家端控制器（挑战需求 A · 买家账号域，任务 D-1 / D-2 / D-4）。
 *
 * <p>本文件由董嘉润独占（见 .github/CODEOWNERS），只放买家账号域的 5 个接口：
 * <pre>
 * POST /api/buyers/register   注册（无鉴权）
 * POST /api/buyers/login      登录（无鉴权）
 * POST /api/buyers/send-code  手机号登录验证码（无鉴权，D5-2）
 * POST /api/buyers/login-by-code 手机号 + 验证码登录（无鉴权，D5-2）
 * POST /api/buyers/logout     退出登录（买家登录态）
 * GET  /api/buyers/me         当前登录买家（买家登录态）
 * GET  /api/buyers/history    我的历史（买家登录态，10 条/页）
 * </pre>
 *
 * <p><b>路径口径</b>：按 W-2（接口设计 v2 §0.1）统稿结论，买家端路径<b>唯一</b>为 {@code /api/buyers/*}。
 * 早期为兼容 Wiki 旧稿而同时挂载的 {@code /api/buyer/*} 单数字别名已于 2026-10-29 删除
 * （评审 PR #5 时清理，见接口设计 v2 §0.1）；调用方请统一改用复数字形。
 *
 * <p><b>W3-5 退役登记（迭代 3 挑战需求 B）</b>：迭代 2 遗留的 {@code GET /api/product}
 * （旧「当前商品」入口，原委托 {@code IntentService.activeProduct()}）随意向队列整套删除；
 * 现由 {@code GET /api/products} 与 {@code GET /api/products/{id}} 承接。
 * 原 {@code POST /api/intents} 及三个口令码端点按 B.1.1-2/3、C6 / A.2.2-9 / A.2.4-2 已整体退役，
 * 历史契约见 tag {@code v0.2-iter2.1}。涉及本文件时请 @jrdong666 审核（CODEOWNERS）。
 *
 * <p>鉴权：买家 token 从请求头 {@code X-Token} 取（兼容 {@code Authorization: Bearer}），
 * 失效统一 401「未登录或登录已失效」；与卖家 token 分表校验，不混用。
 */
@RestController
@RequiredArgsConstructor
public class BuyerController {

    private final BuyerService buyerService;

    /*
     * W3-5 退役端点（按 B.1.1-2/3、B.1.1-8、C6、A.2.2-6/9、A.2.4-2 删除）：
     *   GET  /api/product                      → GET /api/products、/api/products/{id}
     *   POST /api/intents                      → 购物车 + 订单（POST /api/orders）
     *   GET  /api/intents/lookup/{code}        → 口令码机制废弃（C6 / A.2.2-6）
     *   PUT  /api/intents/lookup/{code}        → 同上（A.2.4-2）
     *   POST /api/intents/lookup/{code}/cancel → 买家取消改走 POST /api/orders/{id}/cancel
     */

    /**
     * 买家注册（FR-D1）。
     * 入参 {username,password,phone,phoneConfirm,defaultLocation?}：
     * 用户名 3–20 位字母数字下划线、忽略大小写唯一；密码 ≥8 且含字母与数字；电话必填并二次确认；
     * 默认交易地点选填。成功返回 {ok:true,buyer:{id,username,phone,defaultLocation,createdAt}}。
     */
    @PostMapping("/api/buyers/register")
    public Map<String, Object> register(@RequestBody Map<String, Object> body) {
        return buyerService.register(str(body.get("username")), str(body.get("password")),
                str(body.get("phone")), str(body.get("phoneConfirm")), str(body.get("defaultLocation")));
    }

    /**
     * 买家登录（FR-D2）。
     * 入参 {username,password}；成功返回 {token,username}，并刷新 token（旧 token 立即失效）；
     * 失败抛 401「用户名或密码错误」。
     */
    @PostMapping("/api/buyers/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body) {
        return buyerService.login(str(body.get("username")), str(body.get("password")));
    }

    /**
     * 手机号验证码（D5-2 / T17）：入参 {phone}。
     * 演示环境返回 demoCode 并打印到服务端日志，方便课程演示；生产应接入短信网关且不返回验证码。
     */
    @PostMapping("/api/buyers/send-code")
    public Map<String, Object> sendCode(@RequestBody(required = false) Map<String, Object> body) {
        return buyerService.sendLoginCode(body == null ? null : str(body.get("phone")));
    }

    /**
     * 手机号 + 验证码登录（D5-2 / T17）：入参 {phone,code}。
     * 未注册手机号按 D5-1 身份锚自动建号；成功后返回 {token,username}。
     */
    @PostMapping("/api/buyers/login-by-code")
    public Map<String, Object> loginByCode(@RequestBody(required = false) Map<String, Object> body) {
        return buyerService.loginByCode(body == null ? null : str(body.get("phone")),
                body == null ? null : str(body.get("code")));
    }

    /** 退出登录（FR-D2）：清空 token，成功返回 {ok:true}。未登录抛 401「未登录或登录已失效」。 */
    @PostMapping("/api/buyers/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        buyerService.logout(token(request));
        return ok();
    }

    /**
     * 当前登录买家（FR-D2）。
     * 返回 {buyer:{id,username,phone,defaultLocation,createdAt}}；供下单页回显联系电话（附三缓解措施）。
     */
    @GetMapping("/api/buyers/me")
    public Map<String, Object> me(HttpServletRequest request) {
        return buyerService.me(token(request));
    }

    /**
     * 我的历史（FR-D4）。
     * 返回 {page,totalPages,total,items[]}；每条含商品名称、下单时间、交易结果（待交易/成功/失败）、交易时间；
     * 按提交时间倒序、10 条/页，不含价格与图片。{@code ?page=n} 从 1 起。
     */
    @GetMapping("/api/buyers/history")
    public Map<String, Object> history(HttpServletRequest request,
                                       @RequestParam(required = false) Integer page) {
        return buyerService.history(token(request), page);
    }

    /** 从 X-Token 或 Authorization: Bearer 头取 token（与 SellerController 保持一致） */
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

    /** null 安全的字符串转换 */
    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 统一成功返回 {ok:true} */
    private Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }
}
