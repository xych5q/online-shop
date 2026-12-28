package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.entity.AddressBook;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.infrastructure.repository.ShipmentJpaRepository;
import com.group1.onlineshop.infrastructure.repository.ShipmentTraceJpaRepository;
import com.group1.onlineshop.repository.AddressBookRepository;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.CartItemRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.repository.ProductRepository;
import com.group1.onlineshop.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 迭代 5 D5-2：订单收货地址（T9~T11）接口测试。
 *
 * <p>覆盖：无地址订单补填、发货前全部状态可改、发货后锁定、无地址禁止发货、
 * 地址归属校验、只改订单快照不写/不改地址簿。
 */
@SpringBootTest
@AutoConfigureMockMvc
class OrderShippingAddressApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderService orderService;

    @Autowired
    private AddressBookRepository addressBookRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private CartItemRepository cartItemRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private BuyerRepository buyerRepository;

    @Autowired
    private ShipmentJpaRepository shipmentJpaRepository;

    @Autowired
    private ShipmentTraceJpaRepository shipmentTraceJpaRepository;

    @BeforeEach
    void cleanUp() {
        shipmentTraceJpaRepository.deleteAll();
        shipmentJpaRepository.deleteAll();
        addressBookRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        productRepository.deleteAll();
        buyerRepository.deleteAll();
    }

    @Test
    void 无地址订单可补填地址并回显() throws Exception {
        String token = registerBuyer("addr");
        Product product = newProduct("键盘", "99.00");
        long orderId = placeOrder(token, product.getId(), 1);

        mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressBody("张三", "13800000001", "浙江省", "杭州市", "学源街 18 号")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.shippingAddress.receiver").value("张三"))
                .andExpect(jsonPath("$.shippingAddress.phone").value("13800000001"))
                .andExpect(jsonPath("$.addressEditable").value(true));

        mockMvc.perform(get("/api/orders/my?page=1").header("X-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].shippingAddress.receiver").value("张三"))
                .andExpect(jsonPath("$.items[0].shippingAddress.phone").value("13800000001"))
                .andExpect(jsonPath("$.items[0].addressEditable").value(true));

        Order order = orderRepository.findById(orderId).orElseThrow();
        assertEquals("张三", order.getReceiverName());
        assertEquals("13800000001", order.getReceiverPhone());
        assertEquals("学源街 18 号", order.getReceiverDetail());
    }

    @Test
    void 发货前各状态均可修改发货后被锁定() throws Exception {
        String token = registerBuyer("addr_state");
        Product product = newProduct("鼠标", "29.00");
        long orderId = placeOrder(token, product.getId(), 1);

        Order.Status[] editable = {
                Order.Status.PLACED, Order.Status.PENDING_PAYMENT, Order.Status.PAID,
                Order.Status.CONFIRMED, Order.Status.PREPARED
        };
        for (int i = 0; i < editable.length; i++) {
            setStatus(orderId, editable[i]);
            String detail = "发货前地址 " + i;
            mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                            .header("X-Token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(addressBody("张三", "13800000001", "浙江省", "杭州市", detail)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.addressEditable").value(true));
            assertEquals(detail, orderRepository.findById(orderId).orElseThrow().getReceiverDetail());
        }

        Order.Status[] locked = {
                Order.Status.SHIPPING, Order.Status.COMPLETED, Order.Status.CANCELLED
        };
        for (Order.Status status : locked) {
            setStatus(orderId, status);
            mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                            .header("X-Token", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(addressBody("李四", "13800000002", "江苏省", "南京市", "不应写入")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("订单已发货或订单已结束，收货地址不可修改"));
        }
        assertEquals("发货前地址 4", orderRepository.findById(orderId).orElseThrow().getReceiverDetail());
    }

    @Test
    void 无地址订单禁止发货补地址后可发货() throws Exception {
        String token = registerBuyer("addr_ship");
        Product product = newProduct("耳机", "199.00");
        long orderId = placeOrder(token, product.getId(), 1);
        setStatus(orderId, Order.Status.PREPARED);
        String seller = sellerToken();

        BizException error = assertThrows(BizException.class,
                () -> orderService.ship(seller, orderId, "顺丰", "SF1234567890"));
        assertEquals("订单缺少有效收货地址，请先补全后再发货", error.getMessage());
        assertEquals(Order.Status.PREPARED, orderRepository.findById(orderId).orElseThrow().getStatus());

        mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressBody("张三", "13800000001", "浙江省", "杭州市", "学源街 18 号")))
                .andExpect(status().isOk());

        orderService.ship(seller, orderId, "顺丰", "SF1234567890");
        Order shipped = orderRepository.findById(orderId).orElseThrow();
        assertEquals(Order.Status.SHIPPING, shipped.getStatus());
        assertFalse(shipped.isShippingAddressEditable());

        mockMvc.perform(get("/api/orders/my?page=1").header("X-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].addressEditable").value(false));
    }

    @Test
    void 越权修改订单地址被拒() throws Exception {
        String owner = registerBuyer("addr_owner");
        String other = registerBuyer("addr_other");
        Product product = newProduct("集线器", "19.90");
        long orderId = placeOrder(owner, product.getId(), 1);

        mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                        .header("X-Token", other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressBody("李四", "13800000002", "江苏省", "南京市", "不应写入")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("无权操作该订单"));
        assertNull(orderRepository.findById(orderId).orElseThrow().getReceiverName());
    }

    @Test
    void 修改订单地址不写入也不修改地址簿() throws Exception {
        String token = registerBuyer("addr_book");
        Product product = newProduct("电源", "59.00");
        long orderId = placeOrder(token, product.getId(), 1);

        MvcResult add = mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressBookBody("董嘉润", "13800001111", "浙江省", "杭州市", "学源街 18 号")))
                .andExpect(status().isOk())
                .andReturn();
        long addressId = objectMapper.readTree(add.getResponse().getContentAsString())
                .get("address").get("id").asLong();
        long countBefore = addressBookRepository.count();

        mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressId\":" + addressId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingAddress.receiver").value("董嘉润"));
        assertEquals(countBefore, addressBookRepository.count(), "复制地址快照不能新增地址簿记录");

        mockMvc.perform(put("/api/orders/" + orderId + "/shipping-address")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressBody("李四", "13800000002", "江苏省", "南京市", "另一个地址")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shippingAddress.receiver").value("李四"));

        AddressBook saved = addressBookRepository.findById(addressId).orElseThrow();
        assertEquals("董嘉润", saved.getReceiver());
        assertEquals("学源街 18 号", saved.getDetail());
        assertEquals(countBefore, addressBookRepository.count());
    }

    private String registerBuyer(String prefix) throws Exception {
        String username = prefix + "_" + (System.currentTimeMillis() % 10000000L);
        String phone = "139" + String.format("%08d", Math.abs(System.nanoTime() % 100000000L));
        String password = "abcd1234";
        mockMvc.perform(post("/api/buyers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password
                                + "\",\"phone\":\"" + phone + "\",\"phoneConfirm\":\"" + phone + "\"}"))
                .andExpect(status().isOk());
        MvcResult result = mockMvc.perform(post("/api/buyers/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private Product newProduct(String name, String price) {
        Product product = new Product();
        product.setName(name);
        product.setDescription("test");
        product.setPrice(new BigDecimal(price));
        product.setStock(10);
        product.setStatus(Product.Status.ON_SALE);
        return productRepository.save(product);
    }

    private long placeOrder(String token, Long productId, int quantity) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":" + productId
                                + ",\"quantity\":" + quantity + "}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("orderId").asLong();
    }

    private void setStatus(long orderId, Order.Status status) {
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.setStatus(status);
        orderRepository.save(order);
    }

    private String sellerToken() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/seller/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"seller123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private String addressBody(String receiver, String phone, String province, String city, String detail) {
        return "{\"receiver\":\"" + receiver + "\",\"phone\":\"" + phone
                + "\",\"province\":\"" + province + "\",\"city\":\"" + city
                + "\",\"detail\":\"" + detail + "\"}";
    }

    private String addressBookBody(String receiver, String phone, String province, String city, String detail) {
        return "{\"receiver\":\"" + receiver + "\",\"phone\":\"" + phone
                + "\",\"province\":\"" + province + "\",\"city\":\"" + city
                + "\",\"detail\":\"" + detail + "\",\"tag\":\"家\"}";
    }
}
