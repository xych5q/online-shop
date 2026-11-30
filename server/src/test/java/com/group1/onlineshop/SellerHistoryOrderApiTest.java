package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderAuditLog;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.OrderAuditLogRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L3-4 历史商品（订单口径）验收测试。
 *
 * <p>需求依据：手工手册 L3-4——累计成交件数、最后成交时间、关联订单明细；FR-S8 按最后成交时间倒序。
 * 口径（组内默认，待组长确认）：历史范围=全部 OFF_SHELF；成交只算 COMPLETED；
 * 未成交商品显示 0/null 排最后；关联订单明细含全部订单（含已取消）。
 *
 * <p>覆盖：鉴权、按最后成交时间倒序、成交件数只算 COMPLETED、未成交排最后、
 * 详情订单明细（买家用户名/数量/状态/成交时间）、只收已下架、分页 10 条。
 */
@SpringBootTest
@AutoConfigureMockMvc
class SellerHistoryOrderApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private BuyerRepository buyerRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private OrderAuditLogRepository orderAuditLogRepository;

    @BeforeEach
    void cleanUp() {
        orderAuditLogRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        productRepository.deleteAll();
        buyerRepository.deleteAll();
    }

    /** 用例 1：不带 token 查历史商品 → 401。 */
    @Test
    void 未登录被拒() throws Exception {
        mockMvc.perform(get("/api/seller/history"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("未登录或登录已失效"));
    }

    /** 用例 2：按最后成交时间倒序，成交件数按 COMPLETED 累计；旧 intentCount 字段已删除。 */
    @Test
    void 按最后成交时间倒序并累计成交件数() throws Exception {
        Buyer buyer = newBuyer("buyerH1");
        LocalDateTime base = LocalDateTime.of(2026, 11, 1, 10, 0);
        Product early = newOffShelfProduct("早成交商品", "100.00", base);
        Product late = newOffShelfProduct("晚成交商品", "200.00", base);

        Order o1 = newOrder("H-1", buyer.getId(), Order.Status.COMPLETED, new BigDecimal("200.00"), base);
        newItem(o1.getId(), early.getId(), 2);
        completedAudit(o1, base.plusHours(1));

        Order o2 = newOrder("H-2", buyer.getId(), Order.Status.COMPLETED, new BigDecimal("600.00"), base);
        newItem(o2.getId(), late.getId(), 3);
        completedAudit(o2, base.plusHours(2));

        mockMvc.perform(get("/api/seller/history").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value("晚成交商品"))
                .andExpect(jsonPath("$.items[0].completedQuantity").value(3))
                .andExpect(jsonPath("$.items[0].lastDealAt").isNotEmpty())
                .andExpect(jsonPath("$.items[1].name").value("早成交商品"))
                .andExpect(jsonPath("$.items[1].completedQuantity").value(2))
                .andExpect(jsonPath("$.items[0].intentCount").doesNotExist());
    }

    /** 用例 3：只有 COMPLETED 计入成交件数，已取消订单不计。 */
    @Test
    void 成交件数只算已完成订单() throws Exception {
        Buyer buyer = newBuyer("buyerH2");
        LocalDateTime base = LocalDateTime.of(2026, 11, 2, 10, 0);
        Product product = newOffShelfProduct("混合订单商品", "50.00", base);

        Order done = newOrder("H-3", buyer.getId(), Order.Status.COMPLETED, new BigDecimal("100.00"), base);
        newItem(done.getId(), product.getId(), 2);
        completedAudit(done, base.plusHours(1));

        Order cancelled = newOrder("H-4", buyer.getId(), Order.Status.CANCELLED, new BigDecimal("500.00"), base.plusMinutes(1));
        newItem(cancelled.getId(), product.getId(), 10);

        mockMvc.perform(get("/api/seller/history").header("X-Token", login()))
                .andExpect(jsonPath("$.items[0].completedQuantity").value(2));
    }

    /** 用例 4：从未成交的下架商品仍显示（件数 0、时间 null），排在有成交的商品之后。 */
    @Test
    void 未成交商品排最后() throws Exception {
        Buyer buyer = newBuyer("buyerH3");
        LocalDateTime base = LocalDateTime.of(2026, 11, 3, 10, 0);
        Product sold = newOffShelfProduct("成交过", "10.00", base);
        newOffShelfProduct("从未成交", "20.00", base.plusMinutes(1));

        Order order = newOrder("H-5", buyer.getId(), Order.Status.COMPLETED, BigDecimal.TEN, base);
        newItem(order.getId(), sold.getId(), 1);
        completedAudit(order, base.plusHours(1));

        mockMvc.perform(get("/api/seller/history").header("X-Token", login()))
                .andExpect(jsonPath("$.items[0].name").value("成交过"))
                .andExpect(jsonPath("$.items[0].completedQuantity").value(1))
                .andExpect(jsonPath("$.items[1].name").value("从未成交"))
                .andExpect(jsonPath("$.items[1].completedQuantity").value(0))
                .andExpect(jsonPath("$.items[1].lastDealAt").value(nullValue()));
    }

    /** 用例 5：历史详情返回关联订单明细（全部订单，含取消），字段齐全。 */
    @Test
    void 详情返回关联订单明细() throws Exception {
        Buyer buyerA = newBuyer("buyerA");
        Buyer buyerB = newBuyer("buyerB");
        LocalDateTime base = LocalDateTime.of(2026, 11, 4, 10, 0);
        Product product = newOffShelfProduct("详情商品", "199.00", base);

        Order done = newOrder("H-6", buyerA.getId(), Order.Status.COMPLETED,
                new BigDecimal("398.00"), base.plusMinutes(1));
        newItem(done.getId(), product.getId(), 2);
        completedAudit(done, base.plusHours(2));

        Order cancelled = newOrder("H-7", buyerB.getId(), Order.Status.CANCELLED,
                new BigDecimal("199.00"), base.plusMinutes(2));
        newItem(cancelled.getId(), product.getId(), 1);

        mockMvc.perform(get("/api/seller/history/" + product.getId()).header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.product.completedQuantity").value(2))
                .andExpect(jsonPath("$.product.lastDealAt").isNotEmpty())
                .andExpect(jsonPath("$.orders.length()").value(2))
                // 按下单时间倒序：取消的 H-7 在前，完成的 H-6 在后
                .andExpect(jsonPath("$.orders[0].orderNo").value("H-7"))
                .andExpect(jsonPath("$.orders[0].buyerUsername").value("buyerB"))
                .andExpect(jsonPath("$.orders[0].quantity").value(1))
                .andExpect(jsonPath("$.orders[0].status").value("CANCELLED"))
                .andExpect(jsonPath("$.orders[0].completedAt").value(nullValue()))
                .andExpect(jsonPath("$.orders[1].orderNo").value("H-6"))
                .andExpect(jsonPath("$.orders[1].buyerUsername").value("buyerA"))
                .andExpect(jsonPath("$.orders[1].quantity").value(2))
                .andExpect(jsonPath("$.orders[1].unitPrice").value(199.00))
                .andExpect(jsonPath("$.orders[1].status").value("COMPLETED"))
                .andExpect(jsonPath("$.orders[1].completedAt").isNotEmpty())
                .andExpect(jsonPath("$.intents").doesNotExist());
    }

    /** 用例 6：历史只收已下架商品；在售商品详情 404、不存在 404。 */
    @Test
    void 只收已下架商品() throws Exception {
        Product onSale = newProduct("在售商品", "10.00", Product.Status.ON_SALE, null);
        Buyer buyer = newBuyer("buyerH4");
        Order order = newOrder("H-8", buyer.getId(), Order.Status.COMPLETED, BigDecimal.TEN, LocalDateTime.now());
        newItem(order.getId(), onSale.getId(), 1);

        mockMvc.perform(get("/api/seller/history").header("X-Token", login()))
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(get("/api/seller/history/" + onSale.getId()).header("X-Token", login()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("历史商品不存在"));
        mockMvc.perform(get("/api/seller/history/999999").header("X-Token", login()))
                .andExpect(status().isNotFound());
    }

    /** 用例 7：每页 10 条，第二页 2 条。 */
    @Test
    void 每页十条() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 11, 5, 10, 0);
        for (int i = 0; i < 12; i++) {
            newOffShelfProduct("分页历史" + i, "1.00", base.plusMinutes(i));
        }
        mockMvc.perform(get("/api/seller/history").header("X-Token", login()))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.total").value(12))
                .andExpect(jsonPath("$.items.length()").value(10));
        mockMvc.perform(get("/api/seller/history?page=2").header("X-Token", login()))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    // ---------- 辅助 ----------

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/seller/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"seller123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private Buyer newBuyer(String username) {
        Buyer buyer = new Buyer();
        buyer.setUsername(username);
        buyer.setPasswordHash("x");
        buyer.setPhone("13800000001");
        buyer.setDefaultLocation("食堂");
        return buyerRepository.save(buyer);
    }

    private Product newOffShelfProduct(String name, String price, LocalDateTime closedAt) {
        return newProduct(name, price, Product.Status.OFF_SHELF, closedAt);
    }

    private Product newProduct(String name, String price, Product.Status status, LocalDateTime closedAt) {
        Product product = new Product();
        product.setName(name);
        product.setPrice(new BigDecimal(price));
        product.setStock(0);
        product.setStatus(status);
        product.setClosedAt(closedAt);
        return productRepository.save(product);
    }

    private Order newOrder(String orderNo, Long buyerId, Order.Status status,
                           BigDecimal totalAmount, LocalDateTime createdAt) {
        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setBuyerId(buyerId);
        order.setLocation("食堂");
        order.setTotalAmount(totalAmount);
        order.setStatus(status);
        order.setCreatedAt(createdAt);
        return orderRepository.save(order);
    }

    private void newItem(Long orderId, Long productId, int quantity) {
        OrderItem item = new OrderItem();
        item.setOrderId(orderId);
        item.setProductId(productId);
        item.setQuantity(quantity);
        orderItemRepository.save(item);
    }

    /** 写一条「推进到 COMPLETED」的审计日志，作为最后成交时间来源 */
    private void completedAudit(Order order, LocalDateTime at) {
        OrderAuditLog log = new OrderAuditLog();
        log.setOrderId(order.getId());
        log.setOrderNo(order.getOrderNo());
        log.setAction(OrderAuditLog.Action.ADVANCE);
        log.setFromStatus("PREPARED");
        log.setToStatus("COMPLETED");
        log.setOperatorType("SELLER");
        log.setOperatorName("admin");
        log.setCreatedAt(at);
        orderAuditLogRepository.save(log);
    }
}
