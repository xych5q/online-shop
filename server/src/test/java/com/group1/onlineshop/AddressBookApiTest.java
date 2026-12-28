package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.AddressBookRepository;
import com.group1.onlineshop.repository.BuyerRepository;
import com.group1.onlineshop.repository.CartItemRepository;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 收货地址簿接口 HTTP 层测试（迭代 4 · D4-3）。
 *
 * <p>需求依据：C.2.3「多个收货地址 + 选其中一个作为默认」+ 本组裁定（SRS v1.8 第 6 章）：
 * 上限 10 个、至少保留 1 个、默认唯一、删除默认前须先改默认（FR-D13）、
 * 下单按地址快照绑定（FR-L2）。
 *
 * <p>覆盖：鉴权、首个默认、唯一默认切换、列表排序、字段校验（必填/手机号/详细地址长度）、
 * 10 个上限、删除保护、越权 404、下单写入快照、不带地址时保持迭代 3 口径。
 */
@SpringBootTest
@AutoConfigureMockMvc
class AddressBookApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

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

    @BeforeEach
    void cleanUp() {
        addressBookRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        productRepository.deleteAll();
        buyerRepository.deleteAll();
    }

    // ---------- 鉴权 ----------

    /** 用例 1：不带 token 查地址列表 → 401。 */
    @Test
    void 未登录查地址被拒() throws Exception {
        mockMvc.perform(get("/api/addresses"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("未登录或登录已失效"));
    }

    /** 用例 2：不带 token 新增地址 → 401。 */
    @Test
    void 未登录新增地址被拒() throws Exception {
        mockMvc.perform(post("/api/addresses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("董嘉润", "13800001111", "浙江省", "杭州市", "学源街 18 号", null, null)))
                .andExpect(status().isUnauthorized());
    }

    // ---------- 新增 / 默认标记 ----------

    /** 用例 3：首个地址自动成为默认，字段原样返回且含 fullText。 */
    @Test
    void 首个地址自动成默认() throws Exception {
        String token = registerBuyer("adra");
        mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("董嘉润", "13800001111", "浙江省", "杭州市", "学源街 18 号 6 幢 302", "家", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.address.receiver").value("董嘉润"))
                .andExpect(jsonPath("$.address.tag").value("家"))
                .andExpect(jsonPath("$.address.defaultAddress").value(true))
                .andExpect(jsonPath("$.address.fullText").value("浙江省杭州市学源街 18 号 6 幢 302（董嘉润 13800001111）"));

        mockMvc.perform(get("/api/addresses").header("X-Token", token))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.max").value(10));
    }

    /** 用例 4：第二个地址默认标记为 false（不抢默认）。 */
    @Test
    void 第二个地址不抢默认() throws Exception {
        String token = registerBuyer("adrb");
        addAddress(token, "家", "学源街 18 号");
        addAddress(token, "公司", "文一西路 969 号");

        mockMvc.perform(get("/api/addresses").header("X-Token", token))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].defaultAddress").value(true))
                .andExpect(jsonPath("$.items[0].tag").value("家"))
                .andExpect(jsonPath("$.items[1].defaultAddress").value(false))
                .andExpect(jsonPath("$.items[1].tag").value("公司"));
    }

    /** 用例 5：设为默认后旧默认自动取消（唯一默认）。 */
    @Test
    void 设为默认唯一() throws Exception {
        String token = registerBuyer("adrc");
        long first = addAddress(token, "家", "学源街 18 号");
        long second = addAddress(token, "公司", "文一西路 969 号");

        mockMvc.perform(post("/api/addresses/" + second + "/default").header("X-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.address.defaultAddress").value(true));

        assertEquals(Boolean.TRUE, addressBookRepository.findById(second).orElseThrow().getDefaultAddress(),
                "新地址成为默认");
        assertEquals(Boolean.FALSE, addressBookRepository.findById(first).orElseThrow().getDefaultAddress(),
                "旧默认被自动取消");
        mockMvc.perform(get("/api/addresses").header("X-Token", token))
                .andExpect(jsonPath("$.items[0].id").value(second))
                .andExpect(jsonPath("$.items[1].id").value(first))
                .andExpect(jsonPath("$.items[1].defaultAddress").value(false));
    }

    // ---------- 字段校验 ----------

    /** 用例 6：缺收货人 → 400，文案来自值对象。 */
    @Test
    void 缺收货人被拒() throws Exception {
        String token = registerBuyer("adrd");
        mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("", "13800001111", "浙江省", "杭州市", "学源街 18 号", null, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("收货地址收件人不能为空"));
    }

    /** 用例 7：手机号不是 11 位数字 → 400。 */
    @Test
    void 手机号格式错误被拒() throws Exception {
        String token = registerBuyer("adre");
        mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("董嘉润", "1380000", "浙江省", "杭州市", "学源街 18 号", null, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("手机号必须是 11 位数字"));
    }

    /** 用例 8：详细地址超过 100 字 → 400。 */
    @Test
    void 详细地址超长被拒() throws Exception {
        String token = registerBuyer("adrf");
        String longDetail = "杭".repeat(101);
        mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("董嘉润", "13800001111", "浙江省", "杭州市", longDetail, null, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("详细地址不能超过 100 个字"));
    }

    /** 用例 9：第 11 个地址被拦截（上限 10）。 */
    @Test
    void 超过十个被拦截() throws Exception {
        String token = registerBuyer("adrg");
        for (int i = 1; i <= 10; i++) {
            addAddress(token, "地址" + i, "学源街 " + i + " 号");
        }
        mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("董嘉润", "13800001111", "浙江省", "杭州市", "第 11 个", null, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("最多保存 10 个收货地址"));
    }

    // ---------- 删除保护 ----------

    /** 用例 10：只剩一个地址时删除被拒（至少保留 1 个）。 */
    @Test
    void 删除最后一个被拒() throws Exception {
        String token = registerBuyer("adrh");
        long only = addAddress(token, "家", "学源街 18 号");
        mockMvc.perform(delete("/api/addresses/" + only).header("X-Token", token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("至少保留一个收货地址，最后一个不能删除"));
    }

    /** 用例 11：默认地址不能直接删，要先改默认（FR-D13）。 */
    @Test
    void 删除默认地址被拒() throws Exception {
        String token = registerBuyer("adri");
        long first = addAddress(token, "家", "学源街 18 号");
        addAddress(token, "公司", "文一西路 969 号");
        mockMvc.perform(delete("/api/addresses/" + first).header("X-Token", token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("删除默认地址前请先把其它地址设为默认"));
    }

    /** 用例 12：删除非默认地址成功，总数减一。 */
    @Test
    void 删除非默认地址成功() throws Exception {
        String token = registerBuyer("adrj");
        addAddress(token, "家", "学源街 18 号");
        long second = addAddress(token, "公司", "文一西路 969 号");
        mockMvc.perform(delete("/api/addresses/" + second).header("X-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.total").value(1));
    }

    /** 用例 13：访问他人地址 → 404（不泄露存在性）。 */
    @Test
    void 越权访问被拒() throws Exception {
        String owner = registerBuyer("adrk");
        long id = addAddress(owner, "家", "学源街 18 号");
        String other = registerBuyer("adrl");
        mockMvc.perform(post("/api/addresses/" + id + "/default").header("X-Token", other))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("地址不存在"));
    }

    // ---------- 下单快照 ----------

    /** 用例 14：下单带 addressId → 订单写入五个收货快照字段（FR-L2）。 */
    @Test
    void 下单写入地址快照() throws Exception {
        String token = registerBuyer("adrm");
        long id = addAddress(token, "家", "学源街 18 号 6 幢 302");
        Product product = newProduct("键盘", "499.00");

        mockMvc.perform(post("/api/orders").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":" + product.getId() + ",\"quantity\":1}],"
                                + "\"addressId\":" + id + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        Order order = orderRepository.findAll().get(0);
        assertEquals("董嘉润", order.getReceiverName());
        assertEquals("13800001111", order.getReceiverPhone());
        assertEquals("浙江省", order.getReceiverProvince());
        assertEquals("杭州市", order.getReceiverCity());
        assertEquals("学源街 18 号 6 幢 302", order.getReceiverDetail());
    }

    /** 用例 15：下单不带 addressId → 保持迭代 3 口径，快照列为空。 */
    @Test
    void 下单不带地址保持旧口径() throws Exception {
        String token = registerBuyer("adrn");
        addAddress(token, "家", "学源街 18 号");
        Product product = newProduct("鼠标垫", "39.00");

        mockMvc.perform(post("/api/orders").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":" + product.getId() + ",\"quantity\":2}]}"))
                .andExpect(status().isOk());

        Order order = orderRepository.findAll().get(0);
        assertNull(order.getReceiverName(), "不带地址时快照列保持为空");
        assertNull(order.getReceiverDetail());
    }

    /** 用例 16：下单带他人地址 → 404，订单不生成。 */
    @Test
    void 下单用他人地址被拒() throws Exception {
        String owner = registerBuyer("adro");
        long foreign = addAddress(owner, "家", "学源街 18 号");
        String buyer = registerBuyer("adrp");
        Product product = newProduct("集线器", "19.90");

        mockMvc.perform(post("/api/orders").header("X-Token", buyer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"productId\":" + product.getId() + ",\"quantity\":1}],"
                                + "\"addressId\":" + foreign + "}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("地址不存在"));
        assertEquals(0, orderRepository.count());
    }

    // ---------- 辅助 ----------

    /** 新增一个地址并返回 id（断言成功） */
    private long addAddress(String token, String tag, String detail) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/addresses").header("X-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addressJson("董嘉润", "13800001111", "浙江省", "杭州市", detail, tag, null)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("address").get("id").asLong();
    }

    private String addressJson(String receiver, String phone, String province, String city,
                               String detail, String tag, Boolean defaultAddress) {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"receiver\":\"").append(receiver).append("\",");
        sb.append("\"phone\":\"").append(phone).append("\",");
        sb.append("\"province\":\"").append(province).append("\",");
        sb.append("\"city\":\"").append(city).append("\",");
        sb.append("\"detail\":\"").append(detail).append("\"");
        if (tag != null) {
            sb.append(",\"tag\":\"").append(tag).append("\"");
        }
        if (defaultAddress != null) {
            sb.append(",\"defaultAddress\":").append(defaultAddress);
        }
        return sb.append("}").toString();
    }

    /** 直接落库一件在售商品（下单测试只关心快照，不关心类别与流水） */
    private Product newProduct(String name, String price) {
        Product product = new Product();
        product.setName(name);
        product.setDescription("test");
        product.setPrice(new BigDecimal(price));
        product.setStock(10);
        product.setStatus(Product.Status.ON_SALE);
        return productRepository.save(product);
    }

    /** 注册并登录一个买家，返回 token（用户名带时间戳避免跨测试重名） */
    private String registerBuyer(String prefix) throws Exception {
        String username = prefix + "_" + (System.currentTimeMillis() % 10000000L);
        String phone = "138" + String.format("%08d", Math.abs(System.nanoTime() % 100000000L));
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
}
