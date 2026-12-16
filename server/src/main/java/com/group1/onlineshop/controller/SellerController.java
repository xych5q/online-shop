package com.group1.onlineshop.controller;

import com.group1.onlineshop.application.ShipmentQueryService;
import com.group1.onlineshop.dto.ProductCategoryUpdateRequest;
import com.group1.onlineshop.dto.ProductPublishRequest;
import com.group1.onlineshop.dto.ProductStockUpdateRequest;
import com.group1.onlineshop.entity.Seller;
import com.group1.onlineshop.service.ProductService;
import com.group1.onlineshop.service.SellerService;
import com.group1.onlineshop.service.ShipmentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 卖家端控制器：17 个 /api/seller/ 接口（14 个既有接口 + 3 个配送物流接口；L3-1 已删除 freeze / unfreeze）。
 * 业务规则与入参出参以 docs/design/接口设计.md 与 docs/design/接口设计-卖家后台管理.md 为准。
 * 鉴权：除 login 外，均从请求头 X-Token（或 Authorization: Bearer）取 token，校验失败抛 401「未登录或登录已失效」。
 *
 * <p><b>已废止端点登记</b>（L3-1，SRS FR-S4「商品只有在售与已下架两态，不提供冻结与解冻」）：
 * {@code POST /api/seller/products/{id}/freeze} 与 {@code POST /api/seller/products/{id}/unfreeze}
 * 随冻结机制整体删除，迭代 2 的历史契约见 tag {@code v0.2-iter2.1}。
 *
 * <p><b>W3-5 退役登记（迭代 3 挑战需求 B）</b>：
 * {@code POST /api/seller/products/{id}/deal/result}（B.1.2-4，订单状态推进 advance 承接）与
 * {@code POST /api/seller/intents/{id}/dispose}（B.1.3-3，订单取消与历史置灰承接）随意向队列整套删除，
 * 历史契约见 tag {@code v0.2-iter2.1}。
 */
@RestController
@RequiredArgsConstructor
public class SellerController {

    private final SellerService sellerService;
    private final ProductService productService;
    private final ShipmentService shipmentService;
    private final ShipmentQueryService shipmentQueryService;

    /**
     * 卖家登录：入参 {username,password}。
     * 成功返回 {token,username} 并刷新 token（旧 token 立即失效）；失败抛 401「用户名或密码错误」。无鉴权。
     */
    @PostMapping("/api/seller/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body) {
        return sellerService.login(str(body.get("username")), str(body.get("password")));
    }

    /**
     * 修改密码：入参 {oldPassword,newPassword}。
     * 规则：验原密码（错误 400「原密码错误」）；新密码 <8 位 400「新密码长度不能少于 8 位」；成功后 BCrypt 重新编码。
     */
    @PostMapping("/api/seller/password")
    public Map<String, Object> changePassword(HttpServletRequest request, @RequestBody Map<String, Object> body) {
        return sellerService.changePassword(token(request),
                str(body.get("oldPassword")), str(body.get("newPassword")));
    }

    /**
     * 工作台总览。
     * 返回 {detail:{product,queue[],currentDeal,pendingFailed[]},canPublish}；queue 带 position；
     * currentDeal 与 pendingFailed 绝不包含口令码；canPublish=true 表示当前无在售/交易中商品。
     */
    @GetMapping("/api/seller/overview")
    public Map<String, Object> overview(HttpServletRequest request) {
        return sellerService.overview(token(request));
    }

    /**
     * 商品列表（卖家后台管理主入口）：GET /api/seller/products?status=all&page=1&size=10。
     * status 取 all/on_sale/off_shelf（两态改造后 frozen、sold_out 不再是合法取值）；按创建时间倒序；page 从 1 起、每页默认 10 条；
     * 每项含 {id,name,status,stock,price,pendingCount,inTransaction,createdAt}。
     * 与 POST 同路径不同方法，不冲突。
     */
    @GetMapping("/api/seller/products")
    public Map<String, Object> products(HttpServletRequest request,
                                        @RequestParam(required = false) String status,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer size) {
        return sellerService.products(token(request), status, page, size);
    }

    /**
     * 发布商品（多商品发布接口）：入参为 ProductPublishRequest DTO（@Valid 触发注解校验）。
     * 校验规则：类别必填（@NotNull categoryId，服务层再验存在且为二级类别）；库存 ≥1（@Min(1)，0/负数拦截）；
     * 图片可选、最多 9 张（@Size(max=9)）；richDescription 富文本 ≤8000 字；名称必填 ≤100 字；价格 >0。
     * 校验失败由全局异常处理器统一返回 400 + 第一条错误文案；
     * 允许多商品并存（已取消「已有商品在售或交易中，需先下架」限制，A.1.1-1）。
     */
    @PostMapping("/api/seller/products")
    public Map<String, Object> publish(HttpServletRequest request,
                                       @Valid @RequestBody ProductPublishRequest body) {
        Seller seller = sellerService.requireAuth(token(request));
        return productService.publish(body, seller.getUsername());
    }

    /*
     * 已废止：POST /api/seller/products/{id}/freeze 与 /{id}/unfreeze。
     * 依据 SRS FR-S4（商品只有两态，不提供冻结与解冻），L3-1 删除，详见类注释废止登记。
     */

    /*
     * W3-5 退役：POST /api/seller/products/{id}/deal/result（B.1.2-4）已删除，
     * 卖家推进改走订单域 POST /api/seller/orders/{id}/advance。
     */

    /**
     * 手动下架：商品置 OFF_SHELF、offShelfReason=MANUAL、closedAt=now；
     * 不再改写意向队列（B.1.1-2/3，整套能力已退役）。
     */
    @PostMapping("/api/seller/products/{id}/offshelf")
    public Map<String, Object> offshelf(HttpServletRequest request, @PathVariable long id) {
        requireAuth(request);
        return productService.offshelf(id);
    }

    /*
     * W3-5 退役：POST /api/seller/intents/{id}/dispose（B.1.3-3）已删除，
     * 结果态展示改由订单 CANCELLED 与历史记录承接。
     */

    /**
     * 商品改挂类别：入参 ProductCategoryUpdateRequest {categoryId}（A.1.2-4）。
     * 规则：商品不存在 404「商品不存在」；已下架商品不可改挂 400「商品已下架」；
     * 目标类别必须存在且为二级类别（服务层校验）。
     */
    @PutMapping("/api/seller/products/{id}/category")
    public Map<String, Object> updateCategory(HttpServletRequest request, @PathVariable long id,
                                              @Valid @RequestBody ProductCategoryUpdateRequest body) {
        requireAuth(request);
        return productService.updateCategory(id, body);
    }

    /**
     * 手动调库存：入参 ProductStockUpdateRequest {stock, reason?}（A.1.3-5）。
     * 规则：目标库存 ≥0（0 转售罄）；每次调整写 stock_log 流水（操作人记卖家用户名）；
     * 售罄商品调回 ≥1 自动恢复在售。
     */
    @PutMapping("/api/seller/products/{id}/stock")
    public Map<String, Object> updateStock(HttpServletRequest request, @PathVariable long id,
                                           @Valid @RequestBody ProductStockUpdateRequest body) {
        Seller seller = sellerService.requireAuth(token(request));
        return productService.updateStock(id, body, seller.getUsername());
    }

    /**
     * 上架：仅手动下架（OFF_SHELF）商品可上架，置 status=ON_SALE；
     * 售罄商品需先补库存（A.1.3-5）；交易成功售出的商品不可上架。
     */
    @PostMapping("/api/seller/products/{id}/onshelf")
    public Map<String, Object> onshelf(HttpServletRequest request, @PathVariable long id) {
        requireAuth(request);
        return productService.onshelf(id);
    }

    /**
     * 历史商品列表（分页）：只查已下架商品，按 closedAt 倒序，每页 10 条，
     * 返回 {page,totalPages,total,items[]}；page 从 1 开始（?page=n）。
     */
    @GetMapping("/api/seller/history")
    public Map<String, Object> history(HttpServletRequest request,
                                       @RequestParam(required = false) Integer page) {
        return sellerService.history(token(request), page);
    }

    /**
     * 历史商品详情与意向流水：意向按 submittedAt 正序，流水里绝不含口令码 code；只读无修改接口。
     */
    @GetMapping("/api/seller/history/{id}")
    public Map<String, Object> historyDetail(HttpServletRequest request, @PathVariable long id) {
        return sellerService.historyDetail(token(request), id);
    }

    /**
     * 客户列表：返回全部已注册买家 {id,username,phone,defaultLocation,createdAt}，按注册时间倒序；
     * 绝不返回 passwordHash 与登录 token（隐私）。
     */
    @GetMapping("/api/seller/customers")
    public Map<String, Object> customers(HttpServletRequest request) {
        return sellerService.customers(token(request));
    }

    /**
     * 购买历史 · 按客户看：某买家的意向历史（排除归档），按提交时间倒序、每页 10 条（?page=n 从 1 起）；
     * 客户不存在 404「客户不存在」；绝不包含口令码。
     */
    @GetMapping("/api/seller/customers/{id}/history")
    public Map<String, Object> customerHistory(HttpServletRequest request, @PathVariable long id,
                                               @RequestParam(required = false) Integer page) {
        return sellerService.customerHistory(token(request), id, page);
    }

    /**
     * 购买历史 · 按商品看意向购买人：某商品的全部意向（含已下架商品的历史意向），按提交时间正序；
     * 排队中意向带 position（从 1 起）；商品不存在 404「商品不存在」；绝不包含口令码。
     */
    @GetMapping("/api/seller/products/{id}/intents")
    public Map<String, Object> productIntents(HttpServletRequest request, @PathVariable long id) {
        return sellerService.productIntents(token(request), id);
    }

    /**
     * 卖家修改运单号（L4-3）：入参 {trackingNo}；运单号只能修改一次。
     * 未发货 400「该订单尚未发货」；已改过 400「运单号只能修改一次」。
     */
    @PutMapping("/api/seller/orders/{orderId}/shipment/tracking-no")
    public Map<String, Object> modifyTrackingNo(HttpServletRequest request, @PathVariable long orderId,
                                                @RequestBody Map<String, Object> body) {
        return shipmentService.modifyTrackingNo(token(request), orderId, str(body.get("trackingNo")));
    }

    /**
     * 卖家推进物流状态（L4-3）：入参 {status}；只能推进到下一状态，跳级/回退 400。
     * 状态取值：PICKED / IN_TRANSIT / OUT_FOR_DELIVERY / DELIVERED。
     */
    @PostMapping("/api/seller/orders/{orderId}/shipment/status")
    public Map<String, Object> advanceShipmentStatus(HttpServletRequest request, @PathVariable long orderId,
                                                     @RequestBody Map<String, Object> body) {
        return shipmentService.advanceStatus(token(request), orderId, str(body.get("status")));
    }

    /** 卖家查物流（L4-2）：未发货返回「待发货」视图；已签收后轨迹保留可查。 */
    @GetMapping("/api/seller/orders/{orderId}/shipment")
    public Map<String, Object> sellerShipment(HttpServletRequest request, @PathVariable long orderId) {
        return shipmentQueryService.sellerView(token(request), orderId);
    }

    /** 鉴权：token 无效时由 SellerService 抛 401「未登录或登录已失效」 */
    private void requireAuth(HttpServletRequest request) {
        sellerService.requireAuth(token(request));
    }

    /** 从 X-Token 或 Authorization: Bearer 头取 token（与原型一致，两者取其一） */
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
}
