package com.group1.onlineshop;

import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.CheckoutSessionItemRepository;
import com.group1.onlineshop.repository.CheckoutSessionRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductRepository;
import com.group1.onlineshop.repository.StockLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ACP 结算会话五端点 HTTP 层集成测试（迭代 5 · W5-4，真实端口适配器）。
 *
 * <p>与纯 Mockito 的 {@link CheckoutSessionServiceTest} 互补：本类启动 Spring 上下文，
 * 验证三个端口适配器（L5-1/L5-2 feed 商品解析、L5-3 原子扣减、D5-1 手机号身份锚）
 * 与 C5-1 横切中间件、控制器事务边界外异常映射的真实串联，以及库存不足/商品不存在整单回滚。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.agent.api-key=test-agent-key")
class CheckoutSessionApiTest {

    private static final String KEY = "test-agent-key";
    private static final String VERSION = "2026-11-19";

    @Autowired private MockMvc mockMvc;
    @Autowired private ProductRepository productRepository;
    @Autowired private CheckoutSessionRepository sessionRepository;
    @Autowired private CheckoutSessionItemRepository itemRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private BuyerRepository buyerRepository;
    @Autowired private StockLogRepository stockLogRepository;

    private Product product;

    @BeforeEach
    void setUp() {
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        itemRepository.deleteAll();
        sessionRepository.deleteAll();
        stockLogRepository.deleteAll();
        buyerRepository.deleteAll();
        productRepository.deleteAll();
        product = newProduct("不锈钢保温杯 500ml", "89.00", 5);
    }

    @Test
    @DisplayName("五端点闭环：真实适配器锁价、扣库存、手机号建号与建单")
    void 五端点闭环() throws Exception {
        String feedId = "P-" + product.getId();
        String createBody = "{\"line_items\":[{\"id\":\"" + feedId + "\",\"quantity\":2}]}";
        MvcResult created = mockMvc.perform(post("/checkout_sessions")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"))
                .andExpect(jsonPath("$.line_items[0].id").value(feedId))
                .andExpect(jsonPath("$.line_items[0].unit_price").value(8900))
                .andExpect(jsonPath("$.totals[0].amount").value(17800))
                .andReturn();
        String sessionId = com.jayway.jsonpath.JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/checkout_sessions/" + sessionId)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"));

        mockMvc.perform(post("/checkout_sessions/" + sessionId)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + feedId + "\",\"quantity\":1}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals[0].amount").value(8900));

        String phone = "13900001234";
        MvcResult completed = mockMvc.perform(post("/checkout_sessions/" + sessionId + "/complete")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buyer\":{\"phone\":\"" + phone + "\"},"
                                + "\"shipping_address\":{\"recipient\":\"张三\",\"phone\":\"" + phone
                                + "\",\"address\":\"测试路 1 号\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("completed"))
                .andExpect(jsonPath("$.order.checkout_session_id").value(sessionId))
                .andExpect(jsonPath("$.order.permalink_url").value(org.hamcrest.Matchers.containsString("/pay.html?orderId=")))
                .andReturn();

        assertEquals(4, productRepository.findById(product.getId()).orElseThrow().getStock());
        Buyer buyer = buyerRepository.findFirstByPhoneOrderByCreatedAtAscIdAsc(phone).orElseThrow();
        assertNotNull(buyer.getId());
        Number orderId = com.jayway.jsonpath.JsonPath.read(completed.getResponse().getContentAsString(), "$.order.orderId");
        assertEquals(sessionId, orderRepository.findById(orderId.longValue()).orElseThrow().getCheckoutSessionId());

        mockMvc.perform(post("/checkout_sessions/" + sessionId + "/cancel")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("SESSION_NOT_CANCELABLE"));
    }

    @Test
    @DisplayName("complete 库存不足返回 409，整单回滚且会话保持 in_progress")
    void complete库存不足回滚() throws Exception {
        product.setStock(1);
        productRepository.save(product);
        String sessionId = createSession("P-" + product.getId(), 2);

        mockMvc.perform(post("/checkout_sessions/" + sessionId + "/complete")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buyer\":{\"phone\":\"13900005678\"}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("invalid_request"))
                .andExpect(jsonPath("$.code").value("STOCK_NOT_ENOUGH"))
                .andExpect(jsonPath("$.param").value("$.line_items[0].quantity"));

        assertEquals(1, productRepository.findById(product.getId()).orElseThrow().getStock());
        assertEquals("in_progress", sessionRepository.findById(sessionId).orElseThrow().getStatus().name().toLowerCase());
        assertEquals(0, orderRepository.count());
        assertEquals(0, stockLogRepository.count());
    }

    @Test
    @DisplayName("complete 商品不存在返回 404 PRODUCT_NOT_FOUND，会话保持 in_progress")
    void complete商品不存在() throws Exception {
        String sessionId = createSession("P-" + product.getId(), 1);
        productRepository.deleteById(product.getId());

        mockMvc.perform(post("/checkout_sessions/" + sessionId + "/complete")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"buyer\":{\"phone\":\"13900009999\"}}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"))
                .andExpect(jsonPath("$.param").value("$.line_items[0].id"));

        assertEquals("in_progress", sessionRepository.findById(sessionId).orElseThrow().getStatus().name().toLowerCase());
        assertEquals(0, orderRepository.count());
    }

    @Test
    @DisplayName("cancel 进行中会话置 canceled 且不碰库存")
    void cancel进行中会话() throws Exception {
        String sessionId = createSession("P-" + product.getId(), 1);

        mockMvc.perform(post("/checkout_sessions/" + sessionId + "/cancel")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("canceled"));

        assertEquals(5, productRepository.findById(product.getId()).orElseThrow().getStock());
        assertEquals(0, orderRepository.count());
        assertTrue(sessionRepository.findById(sessionId).orElseThrow().getStatus()
                == com.group1.onlineshop.entity.CheckoutSession.Status.CANCELED);
    }

    private String createSession(String feedId, int quantity) throws Exception {
        MvcResult result = mockMvc.perform(post("/checkout_sessions")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + feedId + "\",\"quantity\":" + quantity + "}]}"))
                .andExpect(status().isOk())
                .andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private Product newProduct(String name, String price, int stock) {
        Product p = new Product();
        p.setName(name);
        p.setPrice(new BigDecimal(price));
        p.setStock(stock);
        p.setStatus(Product.Status.ON_SALE);
        return productRepository.save(p);
    }

    private String uuid() {
        return UUID.randomUUID().toString();
    }
}
