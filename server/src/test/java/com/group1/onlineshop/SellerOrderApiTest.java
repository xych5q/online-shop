package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.OrderItem;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.BuyerRepository;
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

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L3-3 卖家订单列表接口验收测试。
 *
 * <p>需求依据：SRS FR-S5「下单客户」；线框 us23-seller-order.png 列表样例为用户名（无电话列）。
 * 接口实现属 W3-3（王振涛），本类只做验收，不改 OrderService / SellerOrderController。
 *
 * <p>覆盖：鉴权、空列表、字段（含 buyerUsername）、分页 10 条/页、6 状态筛选（非法值 400）、
 * createdAt 倒序。
 *
 * <p>越界页口径（SRS §5 / P5）：page 超过总页数时取最后一页（W3-3 已实现）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class SellerOrderApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private BuyerRepository buyerRepository;

    @Autowired
    private ProductRepository productRepository;

    @BeforeEach
    void cleanUp() {
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        productRepository.deleteAll();
        buyerRepository.deleteAll();
    }

    /** 用例 1：不带 token 查卖家订单列表 → 401。 */
    @Test
    void 未登录被拒() throws Exception {
        mockMvc.perform(get("/api/seller/orders"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("未登录或登录已失效"));
    }

    /** 用例 2：无订单时返回空列表。 */
    @Test
    void 空列表() throws Exception {
        mockMvc.perform(get("/api/seller/orders").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(10))
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    /** 用例 3：字段齐全——订单号、下单客户用户名、状态、金额、下单时间、商品清单（含 orderId）。 */
    @Test
    void 列表字段齐全含下单客户() throws Exception {
        Buyer buyer = newBuyer("buyerA");
        Product product = newProduct("机械键盘", "199.00");
        Order order = newOrder("NO-001", buyer.getId(), Order.Status.PLACED,
                new BigDecimal("199.00"), LocalDateTime.of(2026, 11, 20, 10, 0));
        newItem(order.getId(), product.getId(), 1);

        mockMvc.perform(get("/api/seller/orders").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].orderId").value(order.getId()))
                .andExpect(jsonPath("$.items[0].orderNo").value("NO-001"))
                .andExpect(jsonPath("$.items[0].buyerUsername").value("buyerA"))
                .andExpect(jsonPath("$.items[0].status").value("PLACED"))
                .andExpect(jsonPath("$.items[0].totalAmount").value(199.00))
                .andExpect(jsonPath("$.items[0].createdAt").isNotEmpty())
                .andExpect(jsonPath("$.items[0].items[0].productId").value(product.getId()))
                .andExpect(jsonPath("$.items[0].items[0].productName").value("机械键盘"))
                .andExpect(jsonPath("$.items[0].items[0].unitPrice").value(199.00))
                .andExpect(jsonPath("$.items[0].items[0].quantity").value(1));
    }

    /** 用例 4：分页——12 笔订单按 10 条/页分两页。 */
    @Test
    void 每页十条() throws Exception {
        Buyer buyer = newBuyer("buyerP");
        LocalDateTime base = LocalDateTime.of(2026, 11, 1, 10, 0);
        for (int i = 0; i < 12; i++) {
            newOrder("PAGE-" + i, buyer.getId(), Order.Status.PLACED,
                    BigDecimal.TEN, base.plusMinutes(i));
        }

        mockMvc.perform(get("/api/seller/orders").header("X-Token", login()))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(10))
                .andExpect(jsonPath("$.total").value(12))
                .andExpect(jsonPath("$.items.length()").value(10));
        mockMvc.perform(get("/api/seller/orders?page=2").header("X-Token", login()))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    /** 用例 5：6 个状态均可筛选；非法状态值 400。 */
    @Test
    void 状态筛选与非法值() throws Exception {
        Buyer buyer = newBuyer("buyerS");
        LocalDateTime base = LocalDateTime.of(2026, 11, 2, 10, 0);
        int i = 0;
        for (Order.Status st : Order.Status.values()) {
            newOrder("ST-" + st.name(), buyer.getId(), st, BigDecimal.ONE, base.plusMinutes(i++));
        }

        for (Order.Status st : Order.Status.values()) {
            mockMvc.perform(get("/api/seller/orders?status=" + st.name()).header("X-Token", login()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].status").value(st.name()));
        }
        // 小写也接受
        mockMvc.perform(get("/api/seller/orders?status=placed").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));

        mockMvc.perform(get("/api/seller/orders?status=abc").header("X-Token", login()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("非法状态")));
    }

    /** 用例 6：按下单时间倒序，最新的排最前。 */
    @Test
    void 按下单时间倒序() throws Exception {
        Buyer buyer = newBuyer("buyerT");
        LocalDateTime base = LocalDateTime.of(2026, 11, 3, 10, 0);
        newOrder("OLD", buyer.getId(), Order.Status.PLACED, BigDecimal.ONE, base);
        newOrder("NEW", buyer.getId(), Order.Status.PLACED, BigDecimal.ONE, base.plusHours(1));

        mockMvc.perform(get("/api/seller/orders").header("X-Token", login()))
                .andExpect(jsonPath("$.items[0].orderNo").value("NEW"))
                .andExpect(jsonPath("$.items[1].orderNo").value("OLD"));
    }

    /** 用例 7（SRS 分页口径）：page 越界取末页，回显末页页码。 */
    @Test
    void 越界取末页() throws Exception {
        Buyer buyer = newBuyer("buyerZ");
        LocalDateTime base = LocalDateTime.of(2026, 11, 6, 10, 0);
        for (int i = 0; i < 12; i++) {
            newOrder("BEYOND-" + i, buyer.getId(), Order.Status.PLACED,
                    BigDecimal.TEN, base.plusMinutes(i));
        }

        mockMvc.perform(get("/api/seller/orders?page=99").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.total").value(12))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    // ---------- 辅助 ----------

    /** 登录卖家账号（admin / seller123） */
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

    private Product newProduct(String name, String price) {
        Product product = new Product();
        product.setName(name);
        product.setPrice(new BigDecimal(price));
        product.setStock(5);
        product.setStatus(Product.Status.ON_SALE);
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
}
