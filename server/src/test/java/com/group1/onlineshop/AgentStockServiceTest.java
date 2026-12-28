package com.group1.onlineshop;

import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.StockLog;
import com.group1.onlineshop.exception.StockNotEnoughException;
import com.group1.onlineshop.repository.ProductRepository;
import com.group1.onlineshop.repository.StockLogRepository;
import com.group1.onlineshop.service.ProductService;
import com.group1.onlineshop.service.StockLine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * L5-3 Agent+ 库存原子扣减/回补测试（W5-2 契约，2026-12-24 确认）。
 *
 * <p>覆盖：单商品扣减、扣至 0 自动下架、库存不足/不存在/已下架的结构化异常、
 * 多商品部分缺货整体失败且 lineIndex 按原始顺序、并发只成功一笔、回补恢复与手动下架不恢复。
 */
@SpringBootTest
class AgentStockServiceTest {

    @Autowired
    private ProductService productService;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private StockLogRepository stockLogRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        stockLogRepository.deleteAll();
        productRepository.deleteAll();
        tx = new TransactionTemplate(transactionManager);
    }

    /** 用例 1：单商品扣减——库存 5 扣 2 → 3，写「成交扣减」流水，Σ=库存。 */
    @Test
    void 单商品原子扣减() {
        Product p = newProduct("扣减商品", 5, Product.Status.ON_SALE, null);
        tx.executeWithoutResult(s -> productService.deductForAgent(List.of(new StockLine(p.getId(), 2))));

        Product after = reload(p.getId());
        assertEquals(3, after.getStock());
        assertEquals(Product.Status.ON_SALE, after.getStatus());
        StockLog last = latestLog(p.getId());
        assertEquals(-2, last.getChangeAmount());
        assertEquals("成交扣减", last.getReason());
        assertEquals("SYSTEM", last.getOperator());
        assertEquals(after.getStock(), sumLogs(p.getId()));
    }

    /** 用例 2：扣至 0 → 自动下架（OFF_SHELF + SOLD_OUT + closedAt）。 */
    @Test
    void 扣至零自动下架() {
        Product p = newProduct("归零商品", 2, Product.Status.ON_SALE, null);
        tx.executeWithoutResult(s -> productService.deductForAgent(List.of(new StockLine(p.getId(), 2))));

        Product after = reload(p.getId());
        assertEquals(0, after.getStock());
        assertEquals(Product.Status.OFF_SHELF, after.getStatus());
        assertEquals("SOLD_OUT", after.getOffShelfReason());
        assertNotNull(after.getClosedAt());
        assertEquals(0, sumLogs(p.getId()));
    }

    /** 用例 3：库存不足——抛结构化异常，库存/流水不变。 */
    @Test
    void 库存不足抛结构化异常且不扣减() {
        Product p = newProduct("不足商品", 2, Product.Status.ON_SALE, null);
        long logsBefore = stockLogRepository.count();

        StockNotEnoughException ex = assertThrows(StockNotEnoughException.class,
                () -> tx.executeWithoutResult(s ->
                        productService.deductForAgent(List.of(new StockLine(p.getId(), 3)))));

        assertEquals(StockNotEnoughException.CODE_STOCK_NOT_ENOUGH, ex.getCode());
        assertEquals(0, ex.getLineIndex());
        assertEquals(p.getId(), ex.getProductId());
        assertEquals(2, ex.getAvailable());
        assertEquals(3, ex.getRequested());
        assertEquals(409, ex.getStatus());
        assertEquals(2, reload(p.getId()).getStock());
        assertEquals(logsBefore, stockLogRepository.count());
    }

    /** 用例 4：多商品部分缺货整体失败，不部分扣减；异常 lineIndex 用原始 lines 下标。 */
    @Test
    void 多商品部分缺货整体失败且lineIndex按原始顺序() {
        Product p1 = newProduct("有货商品", 5, Product.Status.ON_SALE, null);
        Product p2 = newProduct("缺货商品", 1, Product.Status.ON_SALE, null);
        long logsBefore = stockLogRepository.count();

        // 原始顺序：p2 在第 0 行（缺货），p1 在第 1 行；内部按 productId 升序加锁 p1→p2
        List<StockLine> lines = List.of(new StockLine(p2.getId(), 2), new StockLine(p1.getId(), 2));
        StockNotEnoughException ex = assertThrows(StockNotEnoughException.class,
                () -> tx.executeWithoutResult(s -> productService.deductForAgent(lines)));

        assertEquals(StockNotEnoughException.CODE_STOCK_NOT_ENOUGH, ex.getCode());
        assertEquals(0, ex.getLineIndex());
        assertEquals(p2.getId(), ex.getProductId());
        assertEquals(1, ex.getAvailable());
        assertEquals(2, ex.getRequested());
        // 整体失败：p1 也不能被扣
        assertEquals(5, reload(p1.getId()).getStock());
        assertEquals(1, reload(p2.getId()).getStock());
        assertEquals(logsBefore, stockLogRepository.count());
    }

    /** 用例 5：商品不存在 → PRODUCT_NOT_FOUND（404）。 */
    @Test
    void 商品不存在返回PRODUCT_NOT_FOUND() {
        StockNotEnoughException ex = assertThrows(StockNotEnoughException.class,
                () -> tx.executeWithoutResult(s ->
                        productService.deductForAgent(List.of(new StockLine(999999L, 1)))));

        assertEquals(StockNotEnoughException.CODE_PRODUCT_NOT_FOUND, ex.getCode());
        assertEquals(0, ex.getLineIndex());
        assertEquals(999999L, ex.getProductId());
        assertEquals(404, ex.getStatus());
    }

    /** 用例 6：已下架商品（即使有库存）→ STOCK_NOT_ENOUGH，不扣减。 */
    @Test
    void 已下架商品视同库存不足() {
        Product p = newProduct("下架商品", 5, Product.Status.OFF_SHELF, "MANUAL");
        StockNotEnoughException ex = assertThrows(StockNotEnoughException.class,
                () -> tx.executeWithoutResult(s ->
                        productService.deductForAgent(List.of(new StockLine(p.getId(), 1)))));

        assertEquals(StockNotEnoughException.CODE_STOCK_NOT_ENOUGH, ex.getCode());
        assertEquals(5, ex.getAvailable());
        assertEquals(1, ex.getRequested());
        Product after = reload(p.getId());
        assertEquals(5, after.getStock());
        assertEquals(Product.Status.OFF_SHELF, after.getStatus());
        assertEquals("MANUAL", after.getOffShelfReason());
    }

    /** 用例 7：两线程并发扣同一件库存 1 的商品——只成功一笔，另一笔库存不足。 */
    @Test
    void 并发扣减只成功一笔() throws Exception {
        Product p = newProduct("并发商品", 1, Product.Status.ON_SALE, null);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> task = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    tx.executeWithoutResult(s ->
                            productService.deductForAgent(List.of(new StockLine(p.getId(), 1))));
                    return "OK";
                } catch (StockNotEnoughException e) {
                    return e.getCode();
                }
            };
            Future<String> f1 = pool.submit(task);
            Future<String> f2 = pool.submit(task);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            String r1 = f1.get(15, TimeUnit.SECONDS);
            String r2 = f2.get(15, TimeUnit.SECONDS);

            List<String> results = List.of(r1, r2);
            assertEquals(1, results.stream().filter("OK"::equals).count());
            assertEquals(1, results.stream()
                    .filter(StockNotEnoughException.CODE_STOCK_NOT_ENOUGH::equals).count());
        } finally {
            pool.shutdownNow();
        }
        Product after = reload(p.getId());
        assertEquals(0, after.getStock());
        assertEquals(Product.Status.OFF_SHELF, after.getStatus());
        assertEquals(0, sumLogs(p.getId()));
    }

    /** 用例 8：回补后售罄自动下架恢复在售，流水 Σ=库存。 */
    @Test
    void 回补恢复售罄自动下架() {
        Product p = newProduct("售罄恢复商品", 2, Product.Status.ON_SALE, null);
        tx.executeWithoutResult(s -> productService.deductForAgent(List.of(new StockLine(p.getId(), 2))));
        tx.executeWithoutResult(s -> productService.restoreForAgent(List.of(new StockLine(p.getId(), 1))));

        Product after = reload(p.getId());
        assertEquals(1, after.getStock());
        assertEquals(Product.Status.ON_SALE, after.getStatus());
        assertNull(after.getOffShelfReason());
        assertNull(after.getClosedAt());
        assertEquals("取消回补", latestLog(p.getId()).getReason());
        assertEquals(after.getStock(), sumLogs(p.getId()));
    }

    /** 用例 9：手动下架商品回补后库存增加但不恢复在售（G7）。 */
    @Test
    void 手动下架回补不恢复() {
        Product p = newProduct("手动下架商品", 3, Product.Status.OFF_SHELF, "MANUAL");
        tx.executeWithoutResult(s -> productService.restoreForAgent(List.of(new StockLine(p.getId(), 2))));

        Product after = reload(p.getId());
        assertEquals(5, after.getStock());
        assertEquals(Product.Status.OFF_SHELF, after.getStatus());
        assertEquals("MANUAL", after.getOffShelfReason());
        assertEquals(after.getStock(), sumLogs(p.getId()));
    }

    // ---------- 辅助 ----------

    private Product newProduct(String name, int stock, Product.Status status, String offShelfReason) {
        Product product = new Product();
        product.setName(name);
        product.setPrice(new BigDecimal("10.00"));
        product.setStock(stock);
        product.setStatus(status);
        product.setOffShelfReason(offShelfReason);
        product = productRepository.save(product);

        StockLog initial = new StockLog();
        initial.setProductId(product.getId());
        initial.setOperator("SYSTEM");
        initial.setBeforeStock(0);
        initial.setAfterStock(stock);
        initial.setChangeAmount(stock);
        initial.setReason("夹具入库");
        stockLogRepository.save(initial);
        return product;
    }

    private Product reload(Long id) {
        return productRepository.findById(id).orElseThrow();
    }

    private StockLog latestLog(Long productId) {
        List<StockLog> logs = stockLogRepository.findByProductIdOrderByIdDesc(productId);
        return logs.get(0);
    }

    private int sumLogs(Long productId) {
        return stockLogRepository.findByProductIdOrderByIdDesc(productId).stream()
                .mapToInt(StockLog::getChangeAmount)
                .sum();
    }
}
