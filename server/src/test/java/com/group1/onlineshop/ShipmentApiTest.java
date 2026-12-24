package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.infrastructure.repository.ShipmentJpaRepository;
import com.group1.onlineshop.infrastructure.repository.ShipmentTraceJpaRepository;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.service.ShipmentService;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L4-1/L4-2 配送接口验收测试。
 *
 * <p>覆盖：未登录、未发货待发货视图、发货创建后可查、运单号只能改一次、
 * 物流状态只能推进一步、买家只能查自己的订单、轨迹随状态追加。
 *
 * <p>发货事件消费者本期先用 {@link ShipmentService#createFromShippedOrder} 模拟订单域
 * {@code OrderShippedEvent} 的消费入口；与王振涛确认事件类包路径后接真实消费者。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ShipmentApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ShipmentService shipmentService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private BuyerRepository buyerRepository;

    @Autowired
    private ShipmentJpaRepository shipmentJpaRepository;

    @Autowired
    private ShipmentTraceJpaRepository shipmentTraceJpaRepository;

    private Long orderId;
    private String buyerToken;

    @BeforeEach
    void cleanUp() {
        shipmentTraceJpaRepository.deleteAll();
        shipmentJpaRepository.deleteAll();
        orderRepository.deleteAll();
        buyerRepository.deleteAll();

        Buyer buyer = new Buyer();
        buyer.setUsername("shipmentBuyer");
        buyer.setPasswordHash("x");
        buyer.setPhone("13800000001");
        buyer.setDefaultLocation("食堂");
        buyer.setToken("buyer-token-1");
        buyer = buyerRepository.save(buyer);
        buyerToken = buyer.getToken();

        Order order = new Order();
        order.setOrderNo("SHIP-ORDER-1");
        order.setBuyerId(buyer.getId());
        order.setLocation("食堂");
        order.setTotalAmount(new BigDecimal("100.00"));
        order.setStatus(Order.Status.SHIPPING);
        order.setCreatedAt(LocalDateTime.of(2026, 12, 14, 10, 0));
        order.setReceiverName("物流买家");
        order.setReceiverPhone("13800000001");
        order.setReceiverProvince("浙江省");
        order.setReceiverCity("杭州市");
        order.setReceiverDetail("测试地址 1 号");
        orderId = orderRepository.save(order).getId();
    }

    /** 用例 1：不带 token 查买家物流 → 401。 */
    @Test
    void 未登录被拒() throws Exception {
        mockMvc.perform(get("/api/orders/" + orderId + "/shipment"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("未登录或登录已失效"));
    }

    /** 用例 2：未发货时商家查询返回「待发货」，不显示轨迹。 */
    @Test
    void 未发货返回待发货视图() throws Exception {
        mockMvc.perform(get("/api/seller/orders/" + orderId + "/shipment").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.shipped").value(false))
                .andExpect(jsonPath("$.shipment.status").value("PENDING_SHIPMENT"))
                .andExpect(jsonPath("$.shipment.statusLabel").value("待发货"))
                .andExpect(jsonPath("$.shipment.traces").isEmpty());
    }

    /** 用例 3：消费发货事件创建配送单后，商家可查快递公司/运单号/下一状态。 */
    @Test
    void 发货后可查物流() throws Exception {
        createShipment();

        mockMvc.perform(get("/api/seller/orders/" + orderId + "/shipment").header("X-Token", login()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.shipped").value(true))
                .andExpect(jsonPath("$.shipment.carrier").value("ZHONGTO"))
                .andExpect(jsonPath("$.shipment.carrierLabel").value("中通"))
                .andExpect(jsonPath("$.shipment.trackingNo").value("ZT1234567890"))
                .andExpect(jsonPath("$.shipment.status").value("PICKED"))
                .andExpect(jsonPath("$.shipment.statusLabel").value("已揽收"))
                .andExpect(jsonPath("$.shipment.canModifyTrackingNo").value(true))
                .andExpect(jsonPath("$.shipment.nextStatus").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.shipment.traces.length()").value(1));
    }

    /** 用例 4：运单号第一次可改，第二次 400。 */
    @Test
    void 运单号只能修改一次() throws Exception {
        createShipment();

        mockMvc.perform(put("/api/seller/orders/" + orderId + "/shipment/tracking-no")
                        .header("X-Token", login())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trackingNo\":\"ZT9999999999\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.trackingNo").value("ZT9999999999"))
                .andExpect(jsonPath("$.shipment.canModifyTrackingNo").value(false));

        mockMvc.perform(put("/api/seller/orders/" + orderId + "/shipment/tracking-no")
                        .header("X-Token", login())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trackingNo\":\"ZT0000000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("运单号只能修改一次"));
    }

    /** 用例 5：物流状态只能推进一级，跳级 400；买家可查到轨迹。 */
    @Test
    void 状态只能推进一步且买家可查轨迹() throws Exception {
        createShipment();
        String token = login();

        // 跳级：已揽收 → 已签收
        mockMvc.perform(post("/api/seller/orders/" + orderId + "/shipment/status")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/seller/orders/" + orderId + "/shipment/status")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_TRANSIT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.shipment.traces.length()").value(2));

        mockMvc.perform(get("/api/orders/" + orderId + "/shipment").header("X-Token", buyerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.shipment.traces[0].status").value("PICKED"))
                .andExpect(jsonPath("$.shipment.traces[1].status").value("IN_TRANSIT"));
    }

    /** 用例 6：买家只能查自己的订单，他人订单 403。 */
    @Test
    void 买家只能查自己的订单() throws Exception {
        Buyer other = new Buyer();
        other.setUsername("otherBuyer");
        other.setPasswordHash("x");
        other.setPhone("13800000002");
        other.setToken("buyer-token-2");
        buyerRepository.save(other);
        createShipment();

        mockMvc.perform(get("/api/orders/" + orderId + "/shipment").header("X-Token", "buyer-token-2"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("无权查看该订单"));
    }

    /** 用例 7（联调）：/ship 端点 → OrderShippedEvent → 独立事务自动创建 Shipment。 */
    @Test
    void 发货端点经事件创建配送单() throws Exception {
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.setStatus(Order.Status.PREPARED);
        orderRepository.save(order);
        String token = login();

        mockMvc.perform(post("/api/seller/orders/" + orderId + "/ship")
                        .header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"carrier\":\"ZHONGTO\",\"trackingNo\":\"ZT8888888888\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SHIPPING"));

        assertEquals(Order.Status.SHIPPING, orderRepository.findById(orderId).orElseThrow().getStatus());
        mockMvc.perform(get("/api/seller/orders/" + orderId + "/shipment").header("X-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipment.shipped").value(true))
                .andExpect(jsonPath("$.shipment.status").value("PICKED"))
                .andExpect(jsonPath("$.shipment.carrier").value("ZHONGTO"))
                .andExpect(jsonPath("$.shipment.trackingNo").value("ZT8888888888"))
                .andExpect(jsonPath("$.shipment.traces[0].operator").value("SELLER"));
    }

    /** 用例 8（联调）：确认收货仅 SHIPPING 可调用，完成后订单 COMPLETED 且终态不可再确认。 */
    @Test
    void 确认收货仅开始发货订单() throws Exception {
        mockMvc.perform(post("/api/orders/" + orderId + "/confirm-receipt").header("X-Token", buyerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertEquals(Order.Status.COMPLETED, orderRepository.findById(orderId).orElseThrow().getStatus());

        mockMvc.perform(post("/api/orders/" + orderId + "/confirm-receipt").header("X-Token", buyerToken))
                .andExpect(status().isBadRequest());
    }

    // ---------- 辅助 ----------

    /** 模拟订单域 OrderShippedEvent 的消费入口 */
    private void createShipment() {
        shipmentService.createFromShippedOrder(orderId, Carrier.ZHONGTO,
                new TrackingNo("ZT1234567890"), "admin");
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/seller/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"seller123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
}
