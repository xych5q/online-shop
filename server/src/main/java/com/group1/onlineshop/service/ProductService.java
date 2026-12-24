package com.group1.onlineshop.service;

import com.group1.onlineshop.dto.ProductCategoryUpdateRequest;
import com.group1.onlineshop.dto.ProductPublishRequest;
import com.group1.onlineshop.dto.ProductStockUpdateRequest;
import com.group1.onlineshop.entity.Category;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.ProductImage;
import com.group1.onlineshop.entity.StockLog;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.exception.StockNotEnoughException;
import com.group1.onlineshop.repository.CategoryRepository;
import com.group1.onlineshop.repository.ProductImageRepository;
import com.group1.onlineshop.repository.ProductRepository;
import com.group1.onlineshop.repository.StockLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 商品服务：发布、标记交易结果、手动下架、手动调库存、上下架、改挂类别、失败意向处置。
 *
 * <p><b>迭代 3 两态改造（L3-1）与废止能力登记</b>：按 SRS FR-S4「商品只有在售与已下架两态，
 * 不提供冻结与解冻」，删除手动冻结 / 解冻两个接口（原 {@code freeze} / {@code unfreeze} 及
 * {@code frozenBy} / {@code frozenAt} 字段随之废止，实体侧由陈星宇 C3-1 删除）；
 * 售罄不再单独成态，改为「已下架 + {@code offShelfReason=SOLD_OUT}」表达（FR-C4）。
 * 需求依据：FR-S4（两态）、FR-C4（库存归零自动下架、补货可恢复在售）。
 * 发布接口按「多商品发布」需求实现（类别/库存/多图/富文本描述，见 publish 方法注释）。
 *
 * <p><b>迭代 3 · L3-2 库存耦合</b>：本服务对订单域只暴露三个原子方法——
 * {@link #deductStock}（按件扣减）、{@link #restoreStock}（按件回补）、
 * {@link #refreshSaleStatusAfterRestore}（回补后统一判一次是否恢复在售）。
 * 三者均为 {@code Propagation.MANDATORY}：<b>不开事务</b>，事务归属订单域（G16 组内裁定），
 * 保证「订单状态变更 + 库存动作」同成同败。
 *
 * <p><b>迭代 3 · W3-5 退役登记</b>：按 B.1.1-2/3/8、B.1.2-4、B.1.3-3 删除旧意向队列能力——
 * 本类原「标记交易结果 dealResult」「处置失败意向 dispose」及下架/调零库存时改写意向队列的逻辑
 * 已删除；对应端点由 {@code SellerController} 同步下线，业务改由订单域 {@code advance} / {@code cancel} 承接。
 */
@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final ProductImageRepository productImageRepository;
    private final StockLogRepository stockLogRepository;

    /** 上传目录（application.yml: app.upload.dir = ./data/uploads） */
    @Value("${app.upload.dir}")
    private String uploadDir;

    /** 上传文件序号（文件名去重） */
    private final AtomicLong uploadSeq = new AtomicLong();

    /** data:image/(jpeg|png);base64,xxx 图片入参格式 */
    private static final Pattern DATA_URL_PATTERN =
            Pattern.compile("^data:(image/(jpeg|png));base64,(.+)$");

    /** 图片大小上限 5MB（与 multipart 配置一致） */
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    /** 富文本清洗：剥掉 <script> 标签及其内容（大小写不敏感，评审整改五） */
    private static final Pattern SCRIPT_TAG = Pattern.compile(
            "(?is)<script\\b[^>]*>.*?</script\\s*>|<script\\b[^>]*/?>");

    /**
     * 发布商品（多商品发布接口，对齐挑战需求 A 数据模型）。
     * 业务规则（需求迭代）：
     *   1. 类别必填：categoryId 缺失 → 400「商品类别必填」；类别不存在 → 400「类别不存在」；
     *      一级类别不可挂商品（A.1.2-2 必挂二级）→ 400「商品必须挂到二级类别」；
     *   2. 库存校验：stock 必须 ≥1（0 或负数）→ 400「库存必须大于或等于 1」；
     *   3. 多图限制：images 可选（不传时前端显示占位图），传入时 ≤9 张 → 400「图片数量不能超过 9 张」；
     *   4. 富文本描述：richDescription 支持 HTML/Markdown 长文本，≤8000 字（description 简要 ≤2000 字）；
     *   5. 其余沿用原规则：name 去空格后必填且 ≤100 字；price 必须 >0 且保留两位小数（HALF_UP）；
     *   6. 取消「同一时间只允许一件在售商品」限制，允许多商品并存（A.1.1-1）；
     *   7. 图片沿用 data:image/(jpeg|png);base64 约定（单张 ≤5MB），解码落盘，
     *      文件名逐条写入 product_image 表（sortOrder 从 0 起，最小者为主图，与迁移脚本约定一致），
     *      并把主图文件名写入 Product.image 兼容旧展示字段；
     *   8. 发布时写一条初始库存流水（评审整改四）：before=0、after=初始库存、changeAmount=初始库存、
     *      reason=「发布入库」——口径统一为 ΣchangeAmount 恒等于当前库存；
     * 发布成功后商品状态直接为在售（无独立「上架」动作）；商品发布后不可修改（A.1.1-3）；
     * 成功返回 {ok:true, id}——id 为新商品 id（评审意见：避免前端发布后重拉列表）。
     *
     * DTO 注解校验失败时由 GlobalExceptionHandler 先行拦截（400 + 第一条错误文案），
     * 本方法内的校验为服务层二次防御（绕过 DTO 直接调用时同样生效）。
     */
    public Map<String, Object> publish(ProductPublishRequest req, String operator) {
        String name = req.getName() == null ? "" : req.getName().trim();
        Long categoryId = req.getCategoryId();
        String description = req.getDescription() == null ? "" : sanitizeRichText(req.getDescription()).trim();
        // 富文本入库前清洗（评审整改五）：<script> 标签及内容必须被剥掉（description 与 richDescription 同样处理）
        String richDescription = req.getRichDescription() == null ? "" : sanitizeRichText(req.getRichDescription()).trim();
        BigDecimal price = req.getPrice() == null ? null
                : req.getPrice().setScale(2, RoundingMode.HALF_UP);
        Integer stock = req.getStock();
        List<String> images = req.getImages();

        // —— 服务层核心校验（与 DTO 注解规则一致，双保险）——
        if (name.isEmpty()) {
            throw new BizException("商品名称必填");
        }
        if (name.length() > 100) {
            throw new BizException("商品名称不能超过 100 字");
        }
        if (categoryId == null) {
            throw new BizException("商品类别必填");
        }
        Category category = categoryRepository.findById(categoryId)
                .orElseThrow(() -> new BizException("类别不存在"));
        if (category.getParentId() == null) {
            throw new BizException("商品必须挂到二级类别");
        }
        if (description.length() > 2000) {
            throw new BizException("商品描述不能超过 2000 字");
        }
        if (richDescription.length() > 8000) {
            throw new BizException("商品详情不能超过 8000 字");
        }
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BizException("价格必须为大于 0 的数字");
        }
        if (stock == null || stock < 1) {
            throw new BizException("库存必须大于或等于 1");
        }
        if (images != null && images.size() > 9) {
            throw new BizException("图片数量不能超过 9 张");
        }

        Product product = new Product();
        product.setName(name);
        product.setCategoryId(categoryId);
        product.setDescription(description);
        product.setRichDescription(richDescription);
        product.setPrice(price);
        product.setStock(stock);
        product.setStatus(Product.Status.ON_SALE);
        productRepository.save(product);

        // 初始库存入库流水（评审整改四）：ΣchangeAmount 恒等于当前库存，从发布那一刻就成立
        StockLog initialLog = new StockLog();
        initialLog.setProductId(product.getId());
        initialLog.setOperator(operator == null ? "" : operator);
        initialLog.setBeforeStock(0);
        initialLog.setAfterStock(product.getStock());
        initialLog.setChangeAmount(product.getStock());
        initialLog.setReason("发布入库");
        stockLogRepository.save(initialLog);

        // 逐张保存图片并写入 product_image（sortOrder 从 0 开始，最小者即主图）；
        // 图片可整组省略（images 为空），此时不写图片记录、Product.image 保持空，前端显示占位图
        if (images != null && !images.isEmpty()) {
            List<ProductImage> imageList = new ArrayList<>();
            for (int i = 0; i < images.size(); i++) {
                ProductImage pi = new ProductImage();
                pi.setProductId(product.getId());
                pi.setFilename(saveImage(images.get(i)));
                pi.setSortOrder(i);
                imageList.add(pi);
            }
            productImageRepository.saveAll(imageList);
            // 兼容旧展示字段：主图文件名写入 Product.image
            product.setImage(imageList.get(0).getFilename());
            productRepository.save(product);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("id", product.getId());
        return result;
    }

    /*
     * 已废止：手动冻结 freeze / 手动解冻 unfreeze（L3-1，SRS FR-S4 商品只有两态，不提供冻结与解冻）。
     * 迭代 2 的冻结机制（FROZEN + frozenBy='manual'/'auto'）整套移除，历史实现见 v0.2-iter2.1。
     */

    /*
     * W3-5 退役：标记交易结果 dealResult（B.1.2-4，订单状态推进 advance 承接）与
     * 下架时改写意向队列的循环（B.1.1-2/3）已删除，历史实现见 tag v0.2-iter2.1。
     */

    /**
     * 手动下架。
     * 业务规则：商品置 OFF_SHELF、offShelfReason=MANUAL、closedAt=now；
     * 不再改写意向队列（整套能力已按 B.1.1-2/3 退役）。
     */
    public Map<String, Object> offshelf(long id) {
        Product product = loadOnSaleProduct(id);
        product.setStatus(Product.Status.OFF_SHELF);
        product.setOffShelfReason("MANUAL");
        product.setClosedAt(LocalDateTime.now());
        productRepository.save(product);
        return ok();
    }

    /**
     * 商品改挂类别（A.1.2-4）。
     * 规则：商品不存在 404「商品不存在」；已下架（手动）400「商品已下架」（历史只读，售罄自动下架允许改挂）；
     * categoryId 缺失 400「商品类别必填」；类别不存在 400「类别不存在」；一级类别 400「商品必须挂到二级类别」。
     */
    public Map<String, Object> updateCategory(long id, ProductCategoryUpdateRequest req) {
        Product product = loadEditableProduct(id);
        Long categoryId = req.getCategoryId();

        if (categoryId == null) {
            throw new BizException("商品类别必填");
        }
        Category category = categoryRepository.findById(categoryId)
                .orElseThrow(() -> new BizException("类别不存在"));
        if (category.getParentId() == null) {
            throw new BizException("商品必须挂到二级类别");
        }

        product.setCategoryId(categoryId);
        productRepository.save(product);
        return ok();
    }

    /**
     * 手动调库存（A.1.3-5）。
     * 规则：目标库存必填且 ≥0（400「库存不能为负数」）；手动下架商品不可调（历史只读），
     * 售罄自动下架（OFF_SHELF + offShelfReason=SOLD_OUT）允许补货；
     * 每次调整写一条 stock_log 流水（操作人、调整前后、变动量、原因）；
     * 状态联动（两态口径，FR-C4）：
     *   - 在售且调到 0 → OFF_SHELF + offShelfReason='SOLD_OUT' + closedAt=now（售罄自动下架）；旧「队列意向置售罄失效」按 B.1.3-3 退役；
     *   - 售罄自动下架且调到 ≥1 → 回 ON_SALE 并清空下架痕迹（补货恢复在售）；
     * 返回 {ok:true, id, stock, status, updatedAt}。
     */
    public Map<String, Object> updateStock(long id, ProductStockUpdateRequest req, String operator) {
        Product product = loadRestockableProduct(id);
        Integer stock = req.getStock();

        if (stock == null) {
            throw new BizException("库存必填");
        }
        if (stock < 0) {
            throw new BizException("库存不能为负数");
        }

        int before = product.getStock() == null ? 0 : product.getStock();
        int after = stock;

        // 状态联动（两态）：在售调零 → 售罄自动下架；售罄自动下架补货 → 回在售
        if (after == 0 && product.getStatus() == Product.Status.ON_SALE) {
            product.setStatus(Product.Status.OFF_SHELF);
            product.setOffShelfReason("SOLD_OUT");
            product.setClosedAt(LocalDateTime.now());
        } else if (after >= 1 && isSoldOutOffShelf(product)) {
            product.setStatus(Product.Status.ON_SALE);
            product.setOffShelfReason(null);
            product.setClosedAt(null);
        }

        product.setStock(after);
        productRepository.save(product);

        // 库存调整流水（每次调整必记一条）
        StockLog log = new StockLog();
        log.setProductId(product.getId());
        log.setOperator(operator == null ? "" : operator);
        log.setBeforeStock(before);
        log.setAfterStock(after);
        log.setChangeAmount(after - before);
        log.setReason(req.getReason() == null ? null : req.getReason().trim());
        stockLogRepository.save(log);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("id", product.getId());
        result.put("stock", product.getStock());
        result.put("status", product.getStatus().name().toLowerCase());
        result.put("updatedAt", product.getUpdatedAt());
        return result;
    }

    /* ==================== L3-2 库存扣减与回补（订单域耦合，G16） ==================== */

    /**
     * 按件扣减库存（供订单域调用，L3-2 / SRS FR-D7）。
     *
     * <p><b>事务边界（G16 组内裁定，2026-11-18 与王振涛当面定死）</b>：本方法只做「改库存 + 写流水」，
     * <b>不自行开启事务</b>——{@code Propagation.MANDATORY} 要求调用方（订单域 OrderService）必须已在事务中；
     * 扣减与订单状态变更同属一个事务，任一步失败整单回滚，避免双扣或部分扣减。
     *
     * <p><b>调用方式约定</b>：一笔订单 N 件商品 → 订单服务在同一事务内<b>按件循环调用 N 次</b>；
     * G16「只调一次」指<b>库存动作的唯一发起方是订单服务、事务唯一</b>，不限制按件循环。
     * 库存不足时抛 {@link BizException}（RuntimeException 子类），<b>无返回值</b>，
     * 由订单事务整单回滚；调用方<b>不得在事务方法内 catch 后吞掉</b>，否则 Spring 不会回滚。
     * 多件订单建议按 {@code productId} 升序依次扣减，避免两笔订单交叉加行锁造成死锁。
     *
     * <p>业务规则：
     * <ul>
     *   <li>数量必须 &gt; 0，否则 400「数量必须大于 0」</li>
     *   <li>悲观锁读取商品行（并发下单串行化）；库存不足 → 400「库存不足」，不写流水、不改库存</li>
     *   <li>扣减后库存归零 → 自动下架：OFF_SHELF + offShelfReason=SOLD_OUT + closedAt=now（FR-C4）</li>
     *   <li>写一条库存流水：reason=「成交扣减」、operator=SYSTEM、changeAmount=-quantity，
     *       维持 ΣchangeAmount = 当前库存</li>
     * </ul>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deductStock(long productId, int quantity) {
        if (quantity <= 0) {
            throw new BizException("数量必须大于 0");
        }
        Product product = productRepository.lockById(productId)
                .orElseThrow(() -> new BizException("商品不存在", 404));

        int before = product.getStock() == null ? 0 : product.getStock();
        if (before < quantity) {
            throw new BizException("库存不足");
        }
        int after = before - quantity;
        product.setStock(after);
        if (after == 0) {
            // 库存归零自动下架（FR-C4），补货后可恢复在售
            product.setStatus(Product.Status.OFF_SHELF);
            product.setOffShelfReason("SOLD_OUT");
            product.setClosedAt(LocalDateTime.now());
        }
        productRepository.save(product);
        writeStockLog(product.getId(), before, after, -quantity, "成交扣减", "SYSTEM");
    }

    /**
     * 按件回补库存（供订单取消调用，L3-2 / SRS FR-D7）。
     *
     * <p><b>事务边界</b>：与 {@link #deductStock(long, int)} 相同，MANDATORY，
     * 由订单域把「订单置已取消 + 库存回补」放在同一事务内。
     *
     * <p>业务规则：
     * <ul>
     *   <li>数量必须 &gt; 0，否则 400「数量必须大于 0」</li>
     *   <li>写一条库存流水：reason=「取消回补」、operator=SYSTEM、changeAmount=+quantity</li>
     *   <li><b>本方法不改商品状态</b>——组会裁定 G7：N 笔回补全部完成后，
     *       由调用方统一调用 {@link #refreshSaleStatusAfterRestore(long)} 判断一次，
     *       避免逐笔判断把「手动下架」的商品误恢复为在售</li>
     * </ul>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreStock(long productId, int quantity) {
        doRestoreStock(productId, quantity, "取消回补");
    }

    /**
     * 售后退货回补（迭代 4 · D4-2，SRS FR-A5）：与取消回补一样只改库存并写流水，
     * <b>不改变商品状态、不自动恢复在售</b>；事务边界同为 MANDATORY，由售后事务统一提交。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreStockForAfterSale(long productId, int quantity) {
        doRestoreStock(productId, quantity, "售后退货回补");
    }

    private void doRestoreStock(long productId, int quantity, String reason) {
        if (quantity <= 0) {
            throw new BizException("数量必须大于 0");
        }
        Product product = productRepository.lockById(productId)
                .orElseThrow(() -> new BizException("商品不存在", 404));

        int before = product.getStock() == null ? 0 : product.getStock();
        int after = before + quantity;
        product.setStock(after);
        productRepository.save(product);
        writeStockLog(product.getId(), before, after, quantity, reason, "SYSTEM");
    }

    /**
     * 回补完成后的在售状态刷新（G7 组内裁定）。
     *
     * <p>只在「已下架 + offShelfReason=SOLD_OUT + 库存 ≥1」时恢复在售并清空下架痕迹；
     * 卖家手动下架（MANUAL）一律不恢复。由订单域在全部回补结束后按商品调用一次。
     *
     * <p><b>调用方式约定（2026-11-18 与王振涛当面定死）</b>：批量取消时，订单服务先对商品<b>去重</b>
     * （同一商品多笔订单只 refresh 一次），完成全部回补后调用；本方法重复调用无副作用，但不依赖其幂等性。
     *
     * <p>事务边界：MANDATORY，与回补同事务，不单独提交。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refreshSaleStatusAfterRestore(long productId) {
        Product product = productRepository.lockById(productId)
                .orElseThrow(() -> new BizException("商品不存在", 404));
        int stock = product.getStock() == null ? 0 : product.getStock();
        if (isSoldOutOffShelf(product) && stock >= 1) {
            product.setStatus(Product.Status.ON_SALE);
            product.setOffShelfReason(null);
            product.setClosedAt(null);
            productRepository.save(product);
        }
    }

    /* ==================== 迭代 5 · L5-3 Agent+ 库存原子动作（W5-2 契约） ==================== */

    /**
     * Agent+ 批量原子扣减（W5-2 complete 调用，2026-12-24 契约确认）。
     *
     * <p>口径（设计文档 §5.5）：单一 {@code product.stock} 直扣，不用预占；多商品部分缺货
     * <b>整体失败</b>，不部分扣减；库存不足/商品不存在抛 {@link StockNotEnoughException}
     * （携带原始 lineIndex、productId、available、requested），由 W5-2 在事务边界外映射为
     * {@code AgentException}（409 STOCK_NOT_ENOUGH / 404 PRODUCT_NOT_FOUND）。
     *
     * <p>并发与顺序：内部按 {@code productId} 升序逐个悲观锁（防死锁），先全部加锁校验再统一修改；
     * 入参 lines 顺序 = {@code line_items} 顺序，异常 lineIndex 始终是原始下标。
     * 数量为 0/负直接 {@link BizException}（W5-2 先行校验，服务层二次防御）。
     *
     * <p>事务边界：{@code MANDATORY}，由 W5-2 的 @Transactional 统一提交/回滚；
     * 失败时不修改库存、不写流水。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deductForAgent(List<StockLine> lines) {
        TreeMap<Long, Integer> totals = aggregateStockLines(lines);

        // 1) 按 productId 升序加锁（防两笔订单交叉加锁死锁）
        Map<Long, Product> locked = new LinkedHashMap<>();
        for (Map.Entry<Long, Integer> entry : totals.entrySet()) {
            long productId = entry.getKey();
            Product product = productRepository.lockById(productId)
                    .orElseThrow(() -> StockNotEnoughException.productNotFound(
                            firstIndex(lines, productId), productId, entry.getValue()));
            locked.put(productId, product);
        }

        // 2) 全部校验后才修改：任一行不可售/库存不足整体失败，不部分扣减
        for (Map.Entry<Long, Integer> entry : totals.entrySet()) {
            long productId = entry.getKey();
            int quantity = entry.getValue();
            Product product = locked.get(productId);
            int available = product.getStock() == null ? 0 : product.getStock();
            if (product.getStatus() != Product.Status.ON_SALE || available < quantity) {
                throw StockNotEnoughException.stockNotEnough(
                        firstIndex(lines, productId), productId, available, quantity);
            }
        }

        // 3) 统一扣减 + 写流水 + 归零自动下架
        for (Map.Entry<Long, Integer> entry : totals.entrySet()) {
            long productId = entry.getKey();
            int quantity = entry.getValue();
            Product product = locked.get(productId);
            int before = product.getStock() == null ? 0 : product.getStock();
            int after = before - quantity;
            product.setStock(after);
            if (after == 0) {
                product.setStatus(Product.Status.OFF_SHELF);
                product.setOffShelfReason("SOLD_OUT");
                product.setClosedAt(LocalDateTime.now());
            }
            productRepository.save(product);
            writeStockLog(product.getId(), before, after, -quantity, "成交扣减", "SYSTEM");
        }
    }

    /**
     * Agent+ 批量原子回补（L5-3 契约备用入口；当前 W5-2 取消/24h 超时走
     * {@code OrderService.cancelOrder} 的 {@code restoreStock + refreshSaleStatusAfterRestore}，
     * 不要与本方法双回补）。
     *
     * <p>规则：按 productId 升序加锁回补并写「取消回补」流水；全部回补完成后对涉及商品去重，
     * 每个调用一次 {@link #refreshSaleStatusAfterRestore(long)}（G7：只恢复售罄自动下架，
     * 手动下架不恢复）。{@code MANDATORY}，事务归调用方。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreForAgent(List<StockLine> lines) {
        TreeMap<Long, Integer> totals = aggregateStockLines(lines);

        Map<Long, Product> locked = new LinkedHashMap<>();
        for (Map.Entry<Long, Integer> entry : totals.entrySet()) {
            long productId = entry.getKey();
            Product product = productRepository.lockById(productId)
                    .orElseThrow(() -> new BizException("商品不存在", 404));
            locked.put(productId, product);
        }

        for (Map.Entry<Long, Integer> entry : totals.entrySet()) {
            long productId = entry.getKey();
            int quantity = entry.getValue();
            Product product = locked.get(productId);
            int before = product.getStock() == null ? 0 : product.getStock();
            int after = before + quantity;
            product.setStock(after);
            productRepository.save(product);
            writeStockLog(product.getId(), before, after, quantity, "取消回补", "SYSTEM");
        }
        // G7：全部回补完成后按商品去重统一判断一次是否恢复在售
        for (Long productId : totals.keySet()) {
            refreshSaleStatusAfterRestore(productId);
        }
    }

    /** 按 productId 聚合数量（TreeMap 保证升序）；数量/明细非法抛 BizException */
    private TreeMap<Long, Integer> aggregateStockLines(List<StockLine> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new BizException("库存明细不能为空");
        }
        TreeMap<Long, Integer> totals = new TreeMap<>();
        for (StockLine line : lines) {
            if (line == null) {
                throw new BizException("库存明细不能为空");
            }
            if (line.quantity() <= 0) {
                throw new BizException("数量必须大于 0");
            }
            totals.merge(line.productId(), line.quantity(), Integer::sum);
        }
        return totals;
    }

    /** 原始 line_items 下标（同一 productId 多行时取首次出现，异常 param 指向该行） */
    private int firstIndex(List<StockLine> lines, long productId) {
        for (int i = 0; i < lines.size(); i++) {
            StockLine line = lines.get(i);
            if (line != null && line.productId() == productId) {
                return i;
            }
        }
        return 0;
    }

    /** 库存流水落库（成交扣减 / 取消回补共用；reason 与 operator 由调用场景决定） */
    private void writeStockLog(long productId, int before, int after, int change, String reason, String operator) {
        StockLog log = new StockLog();
        log.setProductId(productId);
        log.setOperator(operator);
        log.setBeforeStock(before);
        log.setAfterStock(after);
        log.setChangeAmount(change);
        log.setReason(reason);
        stockLogRepository.save(log);
    }

    /**
     * 上架。
     * 规则：商品不存在 404「商品不存在」；仅已下架（OFF_SHELF）可上架 → ON_SALE 并清空 closedAt/offShelfReason；
     * 售罄自动下架（OFF_SHELF + offShelfReason=SOLD_OUT）400「售罄商品请先补库存」（补库存 ≥1 会自动回在售）；
     * 在售商品 400「仅「已下架」商品可上架」。
     */
    public Map<String, Object> onshelf(long id) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new BizException("商品不存在", 404));
        if (product.getStatus() == Product.Status.OFF_SHELF) {
            if (isSoldOutOffShelf(product)) {
                throw new BizException("售罄商品请先补库存");
            }
            product.setStatus(Product.Status.ON_SALE);
            product.setOffShelfReason(null);
            product.setClosedAt(null);
            productRepository.save(product);
            return ok();
        }
        throw new BizException("仅「已下架」商品可上架");
    }

    /*
     * W3-5 退役：处置失败意向 dispose（void / requeue）按 B.1.3-3 删除，
     * 由订单取消与历史置灰（CANCELLED）承接，端点由 SellerController 同步下线。
     */

    /**
     * 买家侧当前商品（无鉴权）。
     * 业务规则：只返回在售的商品，无则返回 null（前端显示「暂无商品在售」）；不返回任何意向或口令码信息。
     */
    public Map<String, Object> activeProduct() {
        return productRepository
                .findFirstByStatusInOrderByCreatedAtAsc(List.of(Product.Status.ON_SALE))
                .map(this::publicProduct)
                .orElse(null);
    }

    /** 商品对外展示字段（多商品迭代后增加类别/库存/富文本/图片列表） */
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
        // 两态改造（L3-1）：frozenBy 出参随冻结机制一并删除，买家侧只按在售 / 已下架区分
        m.put("publishedAt", p.getCreatedAt());
        return m;
    }

    /** 按 id 加载商品：不存在抛 404 */
    private Product loadProduct(long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> new BizException("商品不存在", 404));
    }

    /** 按 id 加载在售商品：不存在抛 404，已下架抛 400「商品已下架」 */
    private Product loadOnSaleProduct(long id) {
        Product product = loadProduct(id);
        if (product.getStatus() != Product.Status.ON_SALE) {
            throw new BizException("商品已下架");
        }
        return product;
    }

    /**
     * 按 id 加载可编辑商品（改挂类别）：不存在抛 404；
     * 手动下架抛 400「商品已下架」（历史只读）；售罄自动下架允许改挂（与迭代 2 一致）。
     */
    private Product loadEditableProduct(long id) {
        Product product = loadProduct(id);
        if (product.getStatus() == Product.Status.OFF_SHELF && !isSoldOutOffShelf(product)) {
            throw new BizException("商品已下架");
        }
        return product;
    }

    /**
     * 按 id 加载可调库存商品：不存在抛 404；
     * 在售与售罄自动下架（可补货）允许调整；手动下架抛 400「商品已下架」。
     */
    private Product loadRestockableProduct(long id) {
        Product product = loadProduct(id);
        if (product.getStatus() == Product.Status.OFF_SHELF && !isSoldOutOffShelf(product)) {
            throw new BizException("商品已下架");
        }
        return product;
    }

    /** 是否为「售罄自动下架」：两态下售罄不再独立成态，以 OFF_SHELF + offShelfReason=SOLD_OUT 表达 */
    private boolean isSoldOutOffShelf(Product product) {
        return product.getStatus() == Product.Status.OFF_SHELF
                && "SOLD_OUT".equals(product.getOffShelfReason());
    }

    /**
     * 保存图片：校验 data URL 格式与大小，解码后写入上传目录，返回文件名。
     * 业务规则：仅支持 JPG/PNG；内容为空或超过 5MB 均拒绝；文件名 img_<时间戳>_<序号>.<扩展名>。
     */
    private String saveImage(String dataUrl) {
        Matcher m = DATA_URL_PATTERN.matcher(dataUrl);
        if (!m.matches()) {
            throw new BizException("图片格式仅支持 JPG / PNG");
        }
        byte[] buf;
        try {
            buf = Base64.getDecoder().decode(m.group(3));
        } catch (IllegalArgumentException e) {
            throw new BizException("图片格式仅支持 JPG / PNG");
        }
        if (buf.length == 0) {
            throw new BizException("图片内容为空");
        }
        if (buf.length > MAX_IMAGE_BYTES) {
            throw new BizException("图片大小不能超过 5MB");
        }
        String ext = "jpeg".equals(m.group(2)) ? "jpg" : "png";
        String name = "img_" + System.currentTimeMillis() + "_" + uploadSeq.incrementAndGet() + "." + ext;
        try {
            Files.createDirectories(Path.of(uploadDir));
            Files.write(Path.of(uploadDir, name), buf);
        } catch (IOException e) {
            throw new BizException("服务器内部错误", 500);
        }
        return name;
    }

    /** 富文本清洗：剥掉 <script> 标签及其内容（评审整改五） */
    private String sanitizeRichText(String html) {
        return html == null ? "" : SCRIPT_TAG.matcher(html).replaceAll("");
    }

    /** 统一成功返回 {ok: true} */
    private Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }
}
