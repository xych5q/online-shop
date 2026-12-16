package com.group1.onlineshop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderAuditLog;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.Seller;
import com.group1.onlineshop.infrastructure.repository.AfterSaleJpaRepository;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.OrderAuditLogRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductRepository;
import com.group1.onlineshop.repository.SellerRepository;
import com.group1.onlineshop.repository.StockLogRepository;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 迭代 4 D4-2 售后域接口验收测试。
 *
 * <p>覆盖：真实接口契约字段、重复申请拦截、受理/退款结果、退货回补且不自动上架、
 * 驳回后重提一次、待处理撤回，以及订单列表补齐售后所需字段。
 */
@SpringBootTest
@AutoConfigureMockMvc
class AfterSaleApiTest {

    private static final String BUYER_TOKEN = "as-buyer-token";
    private static final String SELLER_TOKEN = "as-seller-token";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AfterSaleJpaRepository afterSaleJpaRepository;
    @Autowired private OrderAuditLogRepository orderAuditLogRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private StockLogRepository stockLogRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private BuyerRepository buyerRepository;
    @Autowired private SellerRepository sellerRepository;

    private Long productId;
    private Long orderId;
    private Long itemId;
    private Product product;
    private Order order;

    @BeforeEach
    void setUp() {
        afterSaleJpaRepository.deleteAll();
        orderAuditLogRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        stockLogRepository.deleteAll();
        productRepository.deleteAll();
        buyerRepository.deleteAll();

        Seller seller = sellerRepository.findByUsername("admin").orElseGet(Seller::new);
        seller.setUsername("admin");
        if (seller.getPasswordHash() == null) seller.setPasswordHash("x");
        seller.setToken(SELLER_TOKEN);
        sellerRepository.save(seller);

        Buyer buyer = new Buyer();
        buyer.setUsername("asBuyer");
        buyer.setPasswordHash("x");
        buyer.setPhone("13800000099");
        buyer.setToken(BUYER_TOKEN);
        buyer = buyerRepository.save(buyer);

        product = new Product();
        product.setName("售后测试商品");
        product.setPrice(new BigDecimal("25.00"));
        product.setStock(10);
        product.setStatus(Product.Status.ON_SALE);
        product.setCreatedAt(LocalDateTime.now());
        product = productRepository.save(product);
        productId = product.getId();

        order = new Order();
        order.setOrderNo("AS-ORDER-" + System.nanoTime());
        order.setBuyerId(buyer.getId());
        order.setTotalAmount(new BigDecimal("50.00"));
        order.setShippingFee(BigDecimal.ZERO);
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setStatus(Order.Status.COMPLETED);
        order.setCreatedAt(LocalDateTime.now().minusDays(1));
        order.setPaymentMethod("ALIPAY");
        order.setPaymentSerialNo("PAY-AS-001");
        order.setPaidAt(LocalDateTime.now().minusDays(1));
        order = orderRepository.save(order);
        orderId = order.getId();

        OrderItem item = new OrderItem();
        item.setOrderId(orderId);
        item.setProductId(productId);
        item.setQuantity(2);
        item = orderItemRepository.save(item);
        itemId = item.getId();

        OrderAuditLog log = new OrderAuditLog();
        log.setOrderId(orderId);
        log.setOrderNo(order.getOrderNo());
        log.setAction(OrderAuditLog.Action.ADVANCE);
        log.setFromStatus(Order.Status.SHIPPING.name());
        log.setToStatus(Order.Status.COMPLETED.name());
        log.setOperatorType("BUYER");
        log.setOperatorName("asBuyer");
        log.setCreatedAt(LocalDateTime.now().minusHours(2));
        orderAuditLogRepository.save(log);
    }

    /** 订单列表补齐 orderItemId、completedAt、memberLevel，前端售后页可真实带入只读订单项编号。 */
    @Test
    void 订单列表返回售后所需字段() throws Exception {
        mockMvc.perform(get("/api/orders/my?page=1").header("X-Token", BUYER_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberLevel").value("REGULAR"))
                .andExpect(jsonPath("$.items[0].completedAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].items[0].orderItemId").value(itemId));
    }

    /** 申请成功、重复待处理申请被拦截、我的售后列表能读到。 */
    @Test
    void 申请售后并拦截重复待处理() throws Exception {
        submit(200);

        mockMvc.perform(get("/api/aftersales/my?page=1").header("X-Token", BUYER_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memberLevel").value("REGULAR"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.items[0].title").value("商品有瑕疵"))
                .andExpect(jsonPath("$.items[0].orderItemId").value(itemId));

        mockMvc.perform(post("/api/aftersales").header("X-Token", BUYER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applyJson()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("该订单项已有处理中的售后申请，请勿重复提交"));
    }

    /** 商家受理后录入退款结果：退款不改订单状态、不回补库存，订单项实付金额进入结果。 */
    @Test
    void 商家受理退款结果不改订单状态() throws Exception {
        submit(200);
        long afterSaleId = onlyAfterSaleId();

        mockMvc.perform(post("/api/seller/aftersales/" + afterSaleId + "/accept")
                        .header("X-Token", SELLER_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.afterSale.status").value("PENDING"))
                .andExpect(jsonPath("$.afterSale.accepted").value(true));

        mockMvc.perform(post("/api/seller/aftersales/" + afterSaleId + "/result")
                        .header("X-Token", SELLER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resultType\":\"REFUND\",\"result\":\"已原路退款\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.afterSale.status").value("COMPLETED"))
                .andExpect(jsonPath("$.afterSale.resultType").value("REFUND"))
                .andExpect(jsonPath("$.afterSale.result").value("已原路退款"));

        assertEquals(Order.Status.COMPLETED, orderRepository.findById(orderId).orElseThrow().getStatus());
        assertEquals(10, productRepository.findById(productId).orElseThrow().getStock());
    }

    /** 退货回补库存，但不自动恢复在售（售罄自动下架商品保持已下架）。 */
    @Test
    void 退货回补不自动重新上架() throws Exception {
        product.setStock(0);
        product.setStatus(Product.Status.OFF_SHELF);
        product.setOffShelfReason("SOLD_OUT");
        productRepository.save(product);

        submit(200);
        long afterSaleId = onlyAfterSaleId();
        mockMvc.perform(post("/api/seller/aftersales/" + afterSaleId + "/result")
                        .header("X-Token", SELLER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resultType\":\"RETURN\",\"result\":\"同意退货\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.afterSale.status").value("COMPLETED"));

        Product after = productRepository.findById(productId).orElseThrow();
        assertEquals(2, after.getStock());
        assertEquals(Product.Status.OFF_SHELF, after.getStatus());
        assertEquals("SOLD_OUT", after.getOffShelfReason());
    }

    /** 待处理可撤回；驳回后只允许重提一次，第二次驳回后不能再申请。 */
    @Test
    void 撤回与驳回重提次数() throws Exception {
        submit(200);
        long firstId = onlyAfterSaleId();
        mockMvc.perform(post("/api/aftersales/" + firstId + "/withdraw").header("X-Token", BUYER_TOKEN))
                .andExpect(status().isOk());
        assertEquals(0, afterSaleJpaRepository.count());

        submit(200);
        long secondId = onlyAfterSaleId();
        mockMvc.perform(post("/api/seller/aftersales/" + secondId + "/reject")
                        .header("X-Token", SELLER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rejectReason\":\"凭证不清晰\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.afterSale.status").value("REJECTED"))
                .andExpect(jsonPath("$.afterSale.rejectReason").value("凭证不清晰"));

        submit(200);
        long thirdId = onlyAfterSaleId();
        mockMvc.perform(post("/api/seller/aftersales/" + thirdId + "/reject")
                        .header("X-Token", SELLER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rejectReason\":\"不符合售后条件\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/aftersales").header("X-Token", BUYER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applyJson()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("该订单项售后申请次数已达上限"));
    }

    /** 商品归属非法（他人订单）被拒；非交易完成订单也被拒。 */
    @Test
    void 非本人或未完成订单不能申请() throws Exception {
        Buyer other = new Buyer();
        other.setUsername("asOther");
        other.setPasswordHash("x");
        other.setPhone("13800000100");
        other.setToken("as-other-token");
        buyerRepository.save(other);

        mockMvc.perform(post("/api/aftersales").header("X-Token", "as-other-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applyJson()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("无权申请该订单的售后"));

        order.setStatus(Order.Status.SHIPPING);
        orderRepository.save(order);
        mockMvc.perform(post("/api/aftersales").header("X-Token", BUYER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applyJson()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("只有交易完成的订单可以申请售后"));
    }

    // ---------- helpers ----------

    private String applyJson() throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", orderId);
        body.put("orderItemId", itemId);
        body.put("productName", "前端回填名称不采信");
        body.put("title", "商品有瑕疵");
        body.put("description", "收到后发现屏幕有一条划痕，申请退货。");
        body.put("imageUrls", List.of("a.jpg", "b.png"));
        return objectMapper.writeValueAsString(body);
    }

    private MvcResult submit(int expectedStatus) throws Exception {
        return mockMvc.perform(post("/api/aftersales").header("X-Token", BUYER_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(applyJson()))
                .andExpect(status().is(expectedStatus))
                .andReturn();
    }

    private long onlyAfterSaleId() {
        return afterSaleJpaRepository.findAll().stream()
                .filter(a -> "PENDING".equals(a.getStatus()))
                .findFirst()
                .orElseThrow()
                .getId();
    }
}
