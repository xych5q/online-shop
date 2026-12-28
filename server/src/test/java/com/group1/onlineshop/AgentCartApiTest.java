package com.group1.onlineshop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.agent.AgentCart;
import com.group1.onlineshop.agent.AgentCartRepository;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.ProductRepository;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Agent+ 阶段 2 购物车（J5-1）接口 HTTP 层测试。
 *
 * <p>覆盖（设计文档 4.1 + 附录 B T2/T6/T8）：
 * <ul>
 *   <li>创建（201，金额整数分、totals 含 subtotal/total、continue_url 返回、expires_at 24h）；</li>
 *   <li>检索；全量替换（含空数组清空）；取消后 404；</li>
 *   <li>整单失败（T2）：商品不存在 / 下架 / 库存 0 / 超库存 → 400，原车不变；</li>
 *   <li>过期访问返 404 CART_NOT_FOUND（T8）。</li>
 * </ul>
 *
 * <p>鉴权 / API-Version / 幂等键由横切中间件处理，本类通过固定 key 通过鉴权，
 * 不重复测横切（已有 {@link AgentCrossCuttingTest}）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.agent.api-key=test-agent-key")
class AgentCartApiTest {

    private static final String KEY = "test-agent-key";
    private static final String VERSION = "2026-11-19";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private AgentCartRepository cartRepository;

    private Product product;

    @BeforeEach
    void setUp() {
        cartRepository.deleteAll();
        productRepository.deleteAll();
        product = newProduct("不锈钢保温杯 500ml", "89.00", 10, Product.Status.ON_SALE);
    }

    // ---------------------------------------------------------------- 创建

    @Test
    @DisplayName("创建购物车返回 201，金额整数分，totals 含 subtotal 与 total")
    void 创建购物车() throws Exception {
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + product.getId() + "\",\"quantity\":2}],"
                                + "\"buyer\":{\"id\":\"buyer-01\",\"name\":\"顾客\",\"phone\":\"13800000001\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.currency").value("CNY"))
                .andExpect(jsonPath("$.line_items[0].item.id").value(String.valueOf(product.getId())))
                .andExpect(jsonPath("$.line_items[0].item.name").value("不锈钢保温杯 500ml"))
                .andExpect(jsonPath("$.line_items[0].item.unit_amount").value(8900))
                .andExpect(jsonPath("$.line_items[0].quantity").value(2))
                .andExpect(jsonPath("$.line_items[0].totals[0].amount").value(17800))
                .andExpect(jsonPath("$.totals[0].type").value("subtotal"))
                .andExpect(jsonPath("$.totals[0].amount").value(17800))
                .andExpect(jsonPath("$.totals[1].type").value("total"))
                .andExpect(jsonPath("$.totals[1].amount").value(17800))
                .andExpect(jsonPath("$.buyer.phone").value("13800000001"))
                .andExpect(jsonPath("$.continue_url").value(org.hamcrest.Matchers.containsString("cart_id=")))
                .andExpect(jsonPath("$.expires_at").isNotEmpty());
    }

    @Test
    @DisplayName("用 feed 标准 id「P-<数字>」创建购物车成功（剥掉 P- 前缀解析）")
    void 用Feed标准Id创建购物车() throws Exception {
        // feed 里商品 id 编码为 "P-" + product.id（如 P-10），ACP line_items[].id 即该字符串；
        // 这里用真实商品构造 "P-" + id 验证 parseProductId 能剥掉 P- 前缀解析，并权威回填 feed id。
        String feedId = "P-" + product.getId();
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + feedId + "\",\"quantity\":2}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.line_items[0].item.id").value(feedId))
                .andExpect(jsonPath("$.line_items[0].item.name").value("不锈钢保温杯 500ml"))
                .andExpect(jsonPath("$.line_items[0].item.unit_amount").value(8900))
                .andExpect(jsonPath("$.line_items[0].quantity").value(2))
                .andExpect(jsonPath("$.totals[0].amount").value(17800));
    }

    @Test
    @DisplayName("创建空购物车允许（空 line_items）")
    void 创建空购物车() throws Exception {
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.line_items.length()").value(0))
                .andExpect(jsonPath("$.totals[0].amount").value(0));
    }

    // ---------------------------------------------------------------- 检索

    @Test
    @DisplayName("检索购物车返回权威内容")
    void 检索购物车() throws Exception {
        String id = createCart("1");
        mockMvc.perform(get("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.line_items[0].quantity").value(1))
                .andExpect(jsonPath("$.totals[1].amount").value(8900));
    }

    @Test
    @DisplayName("检索不存在的购物车返回 404 CART_NOT_FOUND")
    void 检索不存在购物车() throws Exception {
        mockMvc.perform(get("/carts/cart_nonexist")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("invalid_request"))
                .andExpect(jsonPath("$.code").value("CART_NOT_FOUND"));
    }

    // ---------------------------------------------------------------- 全量替换

    @Test
    @DisplayName("全量替换 line_items 成功")
    void 全量替换() throws Exception {
        String id = createCart("1");
        mockMvc.perform(put("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + product.getId() + "\",\"quantity\":5}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.line_items[0].quantity").value(5))
                .andExpect(jsonPath("$.totals[0].amount").value(44500));
    }

    @Test
    @DisplayName("PUT 允许空数组清空购物车")
    void 清空购物车() throws Exception {
        String id = createCart("3");
        mockMvc.perform(put("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.line_items.length()").value(0))
                .andExpect(jsonPath("$.totals[0].amount").value(0));
    }

    // ---------------------------------------------------------------- 取消

    @Test
    @DisplayName("取消返回取消前最终状态，再访问返回 404")
    void 取消购物车() throws Exception {
        String id = createCart("2");
        mockMvc.perform(post("/carts/" + id + "/cancel")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.line_items[0].quantity").value(2));

        mockMvc.perform(get("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CART_NOT_FOUND"));
    }

    // ---------------------------------------------------------------- 整单失败 T2

    @Test
    @DisplayName("商品不存在整单失败 404 PRODUCT_NOT_FOUND")
    void 商品不存在() throws Exception {
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"999999\",\"quantity\":1}]}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    @DisplayName("商品已下架整单失败 400 INVALID_PARAMS")
    void 商品已下架() throws Exception {
        Product off = newProduct("下架商品", "10.00", 5, Product.Status.OFF_SHELF);
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + off.getId() + "\",\"quantity\":1}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.line_items[0]"));
    }

    @Test
    @DisplayName("库存为 0 整单失败 409 STOCK_NOT_ENOUGH")
    void 库存为零() throws Exception {
        Product soldOut = newProduct("售罄商品", "10.00", 0, Product.Status.ON_SALE);
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + soldOut.getId() + "\",\"quantity\":1}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STOCK_NOT_ENOUGH"));
    }

    @Test
    @DisplayName("quantity 超库存整单失败 409 STOCK_NOT_ENOUGH，原车不变")
    void 超库存原车不变() throws Exception {
        String id = createCart("1");
        mockMvc.perform(put("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + product.getId() + "\",\"quantity\":99}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STOCK_NOT_ENOUGH"))
                .andExpect(jsonPath("$.param").value("$.line_items[0].quantity"));

        // 原车内容不变
        mockMvc.perform(get("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.line_items[0].quantity").value(1));
    }

    @Test
    @DisplayName("quantity 非正整数返回 400 INVALID_PARAMS")
    void 数量非法() throws Exception {
        mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + product.getId() + "\",\"quantity\":0}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.line_items[0].quantity"));
    }

    // ---------------------------------------------------------------- 过期 T8

    @Test
    @DisplayName("过期购物车访问返回 404 CART_NOT_FOUND")
    void 过期购物车() throws Exception {
        String id = createCart("1");
        AgentCart cart = cartRepository.findById(id).orElseThrow();
        cart.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1));
        cartRepository.save(cart);

        mockMvc.perform(get("/carts/" + id)
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CART_NOT_FOUND"));
    }

    // ---------------------------------------------------------------- 辅助

    private Product newProduct(String name, String price, int stock, Product.Status status) {
        Product p = new Product();
        p.setName(name);
        p.setDescription("test desc");
        p.setPrice(new BigDecimal(price));
        p.setStock(stock);
        p.setStatus(status);
        return productRepository.save(p);
    }

    /** 创建一辆含指定数量商品的购物车，返回其协议 id。 */
    private String createCart(String quantity) throws Exception {
        MvcResult result = mockMvc.perform(post("/carts")
                        .header("Authorization", "Bearer " + KEY)
                        .header("API-Version", VERSION)
                        .header("Idempotency-Key", uuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"line_items\":[{\"id\":\"" + product.getId() + "\",\"quantity\":" + quantity + "}]}"))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private String uuid() {
        return UUID.randomUUID().toString();
    }
}
