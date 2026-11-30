package com.group1.onlineshop.service;

import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Intent;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderAuditLog;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.ProductImage;
import com.group1.onlineshop.entity.Seller;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.IntentRepository;
import com.group1.onlineshop.repository.OrderAuditLogRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductImageRepository;
import com.group1.onlineshop.repository.ProductRepository;
import com.group1.onlineshop.repository.SellerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 卖家端服务：登录鉴权、修改密码、工作台总览、商品列表、历史商品（按订单口径）。
 *
 * <p><b>迭代 3 · L3-4 历史商品改按订单</b>（FR-S8）：历史商品档案不再统计意向流水，
 * 改为订单口径——累计成交件数（仅 COMPLETED）、最后成交时间（订单审计日志中
 * {@code toStatus=COMPLETED} 的时间，缺失时回退下单时间）、关联订单明细（全部订单，含已取消）。
 * 旧 {@code intentCount} 出参随 W3-5「意向与队列整套删除」一并废止。
 */
@Service
@RequiredArgsConstructor
public class SellerService {

    private final SellerRepository sellerRepository;
    private final ProductRepository productRepository;
    private final IntentRepository intentRepository;
    private final ProductImageRepository productImageRepository;
    private final BuyerRepository buyerRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderAuditLogRepository orderAuditLogRepository;

    /** BCrypt 编码器：登录校验与修改密码后重新编码（BCrypt 自带随机盐） */
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    /** 登录 token 随机源 */
    private final SecureRandom random = new SecureRandom();

    /** 历史列表每页条数（application.yml: app.history.page-size = 10） */
    @Value("${app.history.page-size:10}")
    private int historyPageSize;

    /**
     * 卖家登录。
     * 业务规则：用户名或密码错误统一返回 401「用户名或密码错误」（不区分是哪一项错）；
     * 成功后刷新 token 并持久化，旧 token 立即失效；返回 {token, username}。
     */
    public Map<String, Object> login(String username, String password) {
        String uname = username == null ? "" : username.trim();
        String pwd = password == null ? "" : password;
        Seller seller = sellerRepository.findByUsername(uname)
                .orElseThrow(() -> new BizException("用户名或密码错误", 401));
        if (!passwordEncoder.matches(pwd, seller.getPasswordHash())) {
            throw new BizException("用户名或密码错误", 401);
        }
        seller.setToken(newToken());
        sellerRepository.save(seller);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", seller.getToken());
        result.put("username", seller.getUsername());
        return result;
    }

    /**
     * 修改密码。
     * 业务规则：先验原密码，错误抛 400「原密码错误」；新密码长度 < 8 位抛 400「新密码长度不能少于 8 位」；
     * 成功后用 BCrypt 重新编码（每次编码自动换盐）并保存。
     */
    public Map<String, Object> changePassword(String token, String oldPassword, String newPassword) {
        Seller seller = requireAuth(token);
        String oldPwd = oldPassword == null ? "" : oldPassword;
        String newPwd = newPassword == null ? "" : newPassword;
        if (!passwordEncoder.matches(oldPwd, seller.getPasswordHash())) {
            throw new BizException("原密码错误");
        }
        if (newPwd.length() < 8) {
            throw new BizException("新密码长度不能少于 8 位");
        }
        seller.setPasswordHash(passwordEncoder.encode(newPwd));
        sellerRepository.save(seller);
        return ok();
    }

    /**
     * 鉴权：按 X-Token（或 Authorization: Bearer）携带的 token 查卖家。
     * 业务规则：token 为空、查不到均抛 401「未登录或登录已失效」；除 login 外所有 /api/seller/ 接口必须先鉴权。
     */
    public Seller requireAuth(String token) {
        if (token == null || token.isBlank()) {
            throw new BizException("未登录或登录已失效", 401);
        }
        return sellerRepository.findByToken(token.trim())
                .orElseThrow(() -> new BizException("未登录或登录已失效", 401));
    }

    /**
     * 工作台总览。
     * 业务规则：detail 为当前在售商品及其队列/当前交易/待处置失败意向，无在售商品时 detail 为 null；
     * queue 按提交时间正序并带 position（从 1 开始）；
     * currentDeal 与 pendingFailed 均不含口令码 code；
     * canPublish 恒为 true（多商品发布始终允许发布新品）。
     *
     * <p>两态改造（L3-1，SRS FR-S4）：冻结态取消，总览只取在售商品；frozenBy / frozenAt 出参删除。
     * 售罄不再独立成态（OFF_SHELF + offShelfReason=SOLD_OUT），改由商品列表按状态筛选查看。
     */
    public Map<String, Object> overview(String token) {
        requireAuth(token);
        Product product = productRepository
                .findFirstByStatusInOrderByCreatedAtAsc(List.of(Product.Status.ON_SALE))
                .orElse(null);

        Map<String, Object> detail = null;
        if (product != null) {
            Intent currentDeal = intentRepository
                    .findByProductIdAndStatus(product.getId(), Intent.Status.IN_TRANSACTION).orElse(null);
            List<Intent> queue = intentRepository
                    .findByProductIdAndStatusOrderBySubmittedAtAscIdAsc(product.getId(), Intent.Status.QUEUED);
            List<Intent> pendingFailed = intentRepository
                    .findByProductIdAndStatusAndDisposedFalseOrderBySubmittedAtAsc(product.getId(), Intent.Status.FAILED);

            Map<String, Object> productJson = publicProduct(product);
            productJson.put("inTransaction", currentDeal != null);

            List<Map<String, Object>> queueJson = new ArrayList<>();
            for (int i = 0; i < queue.size(); i++) {
                Intent it = queue.get(i);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", it.getId());
                m.put("position", i + 1);
                m.put("name", it.getName());
                m.put("phone", it.getPhone());
                m.put("submittedAt", it.getSubmittedAt());
                queueJson.add(m);
            }

            detail = new LinkedHashMap<>();
            detail.put("product", productJson);
            detail.put("queue", queueJson);
            detail.put("currentDeal", currentDeal == null ? null : intentSummary(currentDeal)); // 不含口令码
            List<Map<String, Object>> pendingFailedJson = new ArrayList<>();
            for (Intent it : pendingFailed) {
                pendingFailedJson.add(intentSummary(it)); // 不含口令码
            }
            detail.put("pendingFailed", pendingFailedJson);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("detail", detail);
        // 多商品发布（A.1.1-1）：发布新品始终被允许，canPublish 恒为 true（评审整改三）
        result.put("canPublish", true);
        return result;
    }

    /**
     * 商品列表（卖家后台管理主入口，评审整改一）。
     * 规则：需卖家鉴权；status 取值 all / on_sale / off_shelf（默认 all），非法值 400「参数错误」；
     * 按创建时间倒序；page 从 1 起、每页 size 条（默认 10），越界取最后一页；
     * 每项含 {id,name,status,stock,price,categoryId,description,imageUrl,images,pendingCount,inTransaction,offShelfReason,createdAt}，
     * 出参另有 {ok,page,pageSize,totalPages,total}——
     * imageUrl 为主图（sortOrder 最小），images 为全部图片（同序，第一条即主图），与买家侧详情页出参同名同序；
     * pendingCount 为该商品排队中意向数，inTransaction 为该商品是否存在进行中交易；
     * 两态改造（L3-1）：frozenBy 出参删除；售罄商品以 off_shelf 状态出现在列表中，
     * offShelfReason=SOLD_OUT 表示售罄自动下架（可补货恢复），MANUAL 表示卖家手动下架，在售为 null。
     */
    public Map<String, Object> products(String token, String status, Integer page, Integer size) {
        requireAuth(token);
        Product.Status filter = parseStatus(status);
        int pageSize = size == null || size < 1 ? historyPageSize : Math.min(size, 100);
        long total = filter == null ? productRepository.count() : productRepository.countByStatus(filter);
        int totalPages = (int) Math.max(1, (total + pageSize - 1) / pageSize);
        int cur = Math.min(Math.max(1, page == null ? 1 : page), totalPages);
        // 双键排序（评审整改）：createdAt 倒序 + id 倒序兜底，同一秒创建的多件商品翻页不重不漏
        Pageable pageable = PageRequest.of(cur - 1, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));

        List<Map<String, Object>> items = new ArrayList<>();
        Page<Product> pageData = filter == null
                ? productRepository.findAll(pageable)
                : productRepository.findByStatus(filter, pageable);
        for (Product p : pageData) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("name", p.getName());
            m.put("status", p.getStatus().name().toLowerCase());
            m.put("stock", p.getStock());
            m.put("price", p.getPrice());
            m.put("categoryId", p.getCategoryId());
            m.put("description", p.getDescription());
            m.put("imageUrl", mainImageUrl(p));
            m.put("images", productImageRepository.findByProductIdOrderBySortOrderAscIdAsc(p.getId()).stream()
                    .map(img -> "/uploads/" + img.getFilename())
                    .toList());
            m.put("pendingCount", intentRepository.countByProductIdAndStatus(p.getId(), Intent.Status.QUEUED));
            m.put("inTransaction", intentRepository
                    .findByProductIdAndStatus(p.getId(), Intent.Status.IN_TRANSACTION).isPresent());
            // 两态下售罄不独立成态：前端据 offShelfReason=SOLD_OUT 显示「售罄」徽标并给补货入口（J3-5）
            m.put("offShelfReason", p.getStatus() == Product.Status.OFF_SHELF ? p.getOffShelfReason() : null);
            m.put("createdAt", p.getCreatedAt());
            items.add(m);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("page", cur);
        result.put("pageSize", pageSize);
        result.put("totalPages", totalPages);
        result.put("total", total);
        result.put("items", items);
        return result;
    }

    /** 主图 = sortOrder 最小的一张；无图时用旧单图字段 image；都没有则返回 null（前端显示占位图，与 CatalogService 同口径） */
    private String mainImageUrl(Product p) {
        return productImageRepository.findFirstByProductIdOrderBySortOrderAscIdAsc(p.getId())
                .map(ProductImage::getFilename)
                .or(() -> java.util.Optional.ofNullable(p.getImage()))
                .map(name -> "/uploads/" + name)
                .orElse(null);
    }

    /** 状态筛选参数解析：all → null（不过滤）；非法值抛 400「参数错误」 */
    private Product.Status parseStatus(String status) {
        if (status == null || status.isBlank() || "all".equalsIgnoreCase(status.trim())) {
            return null;
        }
        try {
            return Product.Status.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BizException("参数错误");
        }
    }

    /**
     * 历史商品列表（分页，L3-4 订单口径）。
     *
     * <p>规则：只查已下架（OFF_SHELF）商品（含售罄自动下架）；按<b>最后成交时间</b>倒序
     * （FR-S8；无成交的排最后，同时间按 closedAt、id 倒序兜底）；每页 10 条，page 从 1 起、越界取末页。
     *
     * <p>返回 {page, totalPages, total, items[]}；每项
     * {id, name, price, imageUrl, publishedAt, closedAt, completedQuantity, lastDealAt}——
     * completedQuantity 只累计 COMPLETED 订单的件数；lastDealAt 取订单审计日志中转为 COMPLETED 的时间。
     * 旧 intentCount 出参已废止（L3-4 / W3-5）。
     */
    public Map<String, Object> history(String token, Integer page) {
        requireAuth(token);
        List<Product> products = productRepository.findByStatusOrderByCreatedAtDesc(Product.Status.OFF_SHELF);
        Map<Long, DealStats> stats = dealStatsByProduct();

        // 最后成交时间倒序；无成交的排最后（nullsLast），再按下架时间、id 倒序兜底
        products.sort(Comparator
                .comparing((Product p) -> lastDealAt(stats, p), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Product::getClosedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Product::getId, Comparator.reverseOrder()));

        int pageSize = Math.max(1, historyPageSize);
        int total = products.size();
        int totalPages = (int) Math.max(1, (total + pageSize - 1) / pageSize);
        int cur = Math.min(Math.max(1, page == null ? 1 : page), totalPages);
        int from = Math.min((cur - 1) * pageSize, total);
        int to = Math.min(from + pageSize, total);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Product p : products.subList(from, to)) {
            DealStats s = stats.get(p.getId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("name", p.getName());
            m.put("price", p.getPrice());
            m.put("imageUrl", mainImageUrl(p));
            m.put("publishedAt", p.getCreatedAt());
            m.put("closedAt", p.getClosedAt());
            m.put("completedQuantity", s == null ? 0 : s.completedQuantity());
            m.put("lastDealAt", s == null ? null : s.lastDealAt());
            items.add(m);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("page", cur);
        result.put("totalPages", totalPages);
        result.put("total", total);
        result.put("items", items);
        return result;
    }

    /**
     * 历史商品详情与关联订单明细（L3-4 订单口径）。
     *
     * <p>规则：只允许查看已下架（OFF_SHELF）商品，否则 404「历史商品不存在」；
     * 关联订单返回该商品的全部订单（含已取消，按 status 区分），按下单时间倒序；
     * 每条含 {orderId, orderNo, buyerUsername, quantity, unitPrice, totalAmount, status, createdAt, completedAt}；
     * 单价取商品当前价（FR-C11 不设价格快照）；只读，无修改/删除。
     */
    public Map<String, Object> historyDetail(String token, long id) {
        requireAuth(token);
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new BizException("历史商品不存在", 404));
        if (product.getStatus() != Product.Status.OFF_SHELF) {
            throw new BizException("历史商品不存在", 404);
        }

        List<OrderItem> links = orderItemRepository.findByProductId(product.getId());
        Map<Long, Integer> quantityByOrder = links.stream()
                .collect(Collectors.toMap(OrderItem::getOrderId, OrderItem::getQuantity, Integer::sum));
        List<Order> orders = orderRepository.findAllById(quantityByOrder.keySet());
        orders.sort(Comparator.comparing(Order::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Order::getId, Comparator.reverseOrder()));

        Map<Long, Buyer> buyers = buyerRepository.findAllById(
                        orders.stream().map(Order::getBuyerId).distinct().toList())
                .stream().collect(Collectors.toMap(Buyer::getId, b -> b));

        List<Map<String, Object>> orderJson = new ArrayList<>();
        int completedQuantity = 0;
        LocalDateTime lastDealAt = null;
        for (Order order : orders) {
            int quantity = quantityByOrder.getOrDefault(order.getId(), 0);
            LocalDateTime completedAt = null;
            if (order.getStatus() == Order.Status.COMPLETED) {
                completedAt = completedAt(order);
                completedQuantity += quantity;
                if (lastDealAt == null || completedAt.isAfter(lastDealAt)) {
                    lastDealAt = completedAt;
                }
            }
            Buyer buyer = buyers.get(order.getBuyerId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderId", order.getId());
            row.put("orderNo", order.getOrderNo());
            row.put("buyerUsername", buyer == null ? "" : buyer.getUsername());
            row.put("quantity", quantity);
            row.put("unitPrice", product.getPrice());
            row.put("totalAmount", order.getTotalAmount());
            row.put("status", order.getStatus().name());
            row.put("createdAt", order.getCreatedAt());
            row.put("completedAt", completedAt);
            orderJson.add(row);
        }

        Map<String, Object> productJson = new LinkedHashMap<>();
        productJson.put("id", product.getId());
        productJson.put("name", product.getName());
        productJson.put("description", product.getDescription());
        productJson.put("price", product.getPrice());
        productJson.put("imageUrl", mainImageUrl(product));
        productJson.put("publishedAt", product.getCreatedAt());
        productJson.put("closedAt", product.getClosedAt());
        productJson.put("completedQuantity", completedQuantity);
        productJson.put("lastDealAt", lastDealAt);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("product", productJson);
        result.put("orders", orderJson);
        return result;
    }

    /** 商品成交统计：累计成交件数 + 最后成交时间（L3-4） */
    private record DealStats(int completedQuantity, LocalDateTime lastDealAt) {
    }

    /** 聚合 COMPLETED 订单的成交件数与最后成交时间；无成交返回空 Map */
    private Map<Long, DealStats> dealStatsByProduct() {
        List<Order> completedOrders = orderRepository.findAll().stream()
                .filter(order -> order.getStatus() == Order.Status.COMPLETED)
                .toList();
        if (completedOrders.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<OrderItem>> itemsByOrder = orderItemRepository
                .findByOrderIdIn(completedOrders.stream().map(Order::getId).toList())
                .stream().collect(Collectors.groupingBy(OrderItem::getOrderId));

        Map<Long, Integer> quantity = new HashMap<>();
        Map<Long, LocalDateTime> lastDeal = new HashMap<>();
        for (Order order : completedOrders) {
            LocalDateTime dealAt = completedAt(order);
            for (OrderItem item : itemsByOrder.getOrDefault(order.getId(), List.of())) {
                quantity.merge(item.getProductId(), item.getQuantity(), Integer::sum);
                lastDeal.merge(item.getProductId(), dealAt,
                        (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        Map<Long, DealStats> stats = new HashMap<>();
        for (Map.Entry<Long, Integer> entry : quantity.entrySet()) {
            stats.put(entry.getKey(), new DealStats(entry.getValue(), lastDeal.get(entry.getKey())));
        }
        return stats;
    }

    /** 取订单「转为 COMPLETED」的时间：优先订单审计日志，缺失时回退下单时间 */
    private LocalDateTime completedAt(Order order) {
        return orderAuditLogRepository.findAllByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                .filter(log -> "COMPLETED".equalsIgnoreCase(log.getToStatus()))
                .map(OrderAuditLog::getCreatedAt)
                .findFirst()
                .orElse(order.getCreatedAt());
    }

    private LocalDateTime lastDealAt(Map<Long, DealStats> stats, Product product) {
        DealStats s = stats.get(product.getId());
        return s == null ? null : s.lastDealAt();
    }

    /**
     * 客户列表（卖家后台）。
     * 规则：需卖家鉴权；返回全部已注册买家，按注册时间倒序；
     * 只返回 {id,username,phone,defaultLocation,createdAt}——绝不返回 passwordHash 与登录 token（隐私）。
     */
    public Map<String, Object> customers(String token) {
        requireAuth(token);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Buyer b : buyerRepository.findAllByOrderByCreatedAtDesc(Pageable.unpaged())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.getId());
            m.put("username", b.getUsername());
            m.put("phone", b.getPhone());
            m.put("defaultLocation", b.getDefaultLocation());
            m.put("createdAt", b.getCreatedAt());
            items.add(m);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("total", items.size());
        result.put("items", items);
        return result;
    }

    /**
     * 购买历史 · 维度一：按客户看。
     * 规则：需卖家鉴权；客户不存在 404「客户不存在」；返回该买家的全部意向历史
     * （排除归档 ARCHIVED），按提交时间倒序、每页 10 条、page 从 1 开始；
     * 每条含 {id,productId,productName,status,submittedAt,dealtAt}，绝不包含口令码。
     */
    public Map<String, Object> customerHistory(String token, long buyerId, Integer page) {
        requireAuth(token);
        if (!buyerRepository.existsById(buyerId)) {
            throw new BizException("客户不存在", 404);
        }
        long total = intentRepository.countByBuyerIdAndStatusNot(buyerId, Intent.Status.ARCHIVED);
        int totalPages = (int) Math.max(1, (total + historyPageSize - 1) / historyPageSize);
        int cur = Math.min(Math.max(1, page == null ? 1 : page), totalPages);
        Pageable pageable = PageRequest.of(cur - 1, historyPageSize);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Intent it : intentRepository.findByBuyerIdAndStatusNotOrderBySubmittedAtDescIdDesc(
                buyerId, Intent.Status.ARCHIVED, pageable)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", it.getId());
            m.put("productId", it.getProductId());
            m.put("productName", productRepository.findById(it.getProductId())
                    .map(Product::getName).orElse(null));
            m.put("status", it.getStatus().name().toLowerCase());
            m.put("submittedAt", it.getSubmittedAt());
            m.put("dealtAt", it.getDealtAt());
            items.add(m);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("page", cur);
        result.put("totalPages", totalPages);
        result.put("total", total);
        result.put("items", items);
        return result;
    }

    /**
     * 购买历史 · 维度二：按商品看意向购买人。
     * 规则：需卖家鉴权；商品不存在 404「商品不存在」；返回该商品的全部意向（含已下架商品的历史意向），
     * 按提交时间正序；每条含 {id,buyerId,username,phone,status,position,submittedAt,dealtAt}——
     * position 仅对排队中（QUEUED）意向计算（从 1 起）；绝不包含口令码。
     */
    public Map<String, Object> productIntents(String token, long productId) {
        requireAuth(token);
        if (!productRepository.existsById(productId)) {
            throw new BizException("商品不存在", 404);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        int queued = 0;
        for (Intent it : intentRepository.findByProductIdOrderBySubmittedAtAsc(productId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", it.getId());
            m.put("buyerId", it.getBuyerId());
            Buyer buyer = it.getBuyerId() == null ? null : buyerRepository.findById(it.getBuyerId()).orElse(null);
            m.put("username", buyer == null ? null : buyer.getUsername());
            m.put("phone", it.getPhone() == null ? (buyer == null ? null : buyer.getPhone()) : it.getPhone());
            m.put("status", it.getStatus().name().toLowerCase());
            // 处置标记（评审整改）：前端用它区分「待处置」与「已作废」的失败意向
            m.put("disposed", it.isDisposed());
            if (it.getStatus() == Intent.Status.QUEUED) {
                queued++;
                m.put("position", queued);
            } else {
                m.put("position", null);
            }
            m.put("submittedAt", it.getSubmittedAt());
            m.put("dealtAt", it.getDealtAt());
            items.add(m);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("total", items.size());
        result.put("items", items);
        return result;
    }

    /** 生成 48 位十六进制随机 token（对应原型的 24 字节随机数转 hex） */
    private String newToken() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /** 意向摘要（卖家侧对外输出，不含口令码） */
    private Map<String, Object> intentSummary(Intent it) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("name", it.getName());
        m.put("phone", it.getPhone());
        m.put("submittedAt", it.getSubmittedAt());
        return m;
    }

    /** 商品对外展示字段（与买家侧 /api/product 保持一致，多商品迭代后增加类别/库存/富文本/图片列表） */
    private Map<String, Object> publicProduct(Product p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        m.put("categoryId", p.getCategoryId());
        m.put("description", p.getDescription());
        m.put("richDescription", p.getRichDescription());
        m.put("price", p.getPrice());
        m.put("stock", p.getStock());
        m.put("imageUrl", p.getImage() == null ? null : "/uploads/" + p.getImage());
        m.put("imageUrls", productImageRepository.findByProductIdOrderBySortOrderAscIdAsc(p.getId())
                .stream().map(pi -> "/uploads/" + pi.getFilename()).toList());
        m.put("status", p.getStatus().name().toLowerCase());
        m.put("publishedAt", p.getCreatedAt());
        return m;
    }

    /** 统一成功返回 {ok: true} */
    private Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }
}
