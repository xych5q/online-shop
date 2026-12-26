package com.group1.onlineshop;

import com.group1.onlineshop.entity.Category;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.ProductImage;
import com.group1.onlineshop.repository.CategoryRepository;
import com.group1.onlineshop.repository.ProductImageRepository;
import com.group1.onlineshop.repository.ProductRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L5-1 商品 feed 接口测试（阶段 1，设计文档 §3.2 / T3 / T4 / T7）。
 *
 * <p>鉴权与 API-Version 由 C5-1 中间件处理，本类同时验证它们对 /api/agent/feed 生效。
 */
@SpringBootTest(properties = {
        "app.agent.api-key=test-key",
        "app.agent.api-version=2026-11-19",
        "app.agent.image-base-url=https://cdn.example.com/uploads"
})
@AutoConfigureMockMvc
class AgentFeedApiTest {

    private static final String AUTH = "Bearer test-key";
    private static final String VERSION = "2026-11-19";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductImageRepository productImageRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    private Long categoryId;

    @BeforeEach
    void cleanUp() {
        productImageRepository.deleteAll();
        productRepository.deleteAll();
        categoryRepository.deleteAll();

        Category root = new Category();
        root.setName("数码");
        root.setParentId(null);
        root = categoryRepository.save(root);
        Category child = new Category();
        child.setName("水具");
        child.setParentId(root.getId());
        categoryId = categoryRepository.save(child).getId();
    }

    /** 用例 1：未带 Bearer token → 401 UNAUTHORIZED。 */
    @Test
    void 未带Bearer被拒() throws Exception {
        mockMvc.perform(get("/api/agent/feed").header("API-Version", VERSION))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 用例 2：缺少 API-Version → 400 INVALID_PARAMS，param 指向请求头。 */
    @Test
    void 缺少版本头被拒() throws Exception {
        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                .andExpect(jsonPath("$.param").value("$.headers.API-Version"));
    }

    /** 用例 3：默认分页 + 字段完整映射（整数分、公网图片、去标签描述、attributes 空对象、UTC 时间）。 */
    @Test
    void 默认分页与字段映射() throws Exception {
        Product product = createProduct("不锈钢保温杯 500ml", "316不锈钢", "<p>保温12小时</p>",
                "89.00", 5, Product.Status.ON_SALE, LocalDateTime.of(2026, 11, 19, 10, 0));
        newImage(product.getId(), "b.png", 1);
        newImage(product.getId(), "a.png", 0);

        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.products.length()").value(1))
                .andExpect(jsonPath("$.products[0].id").value("P-" + product.getId()))
                .andExpect(jsonPath("$.products[0].name").value("不锈钢保温杯 500ml"))
                .andExpect(jsonPath("$.products[0].price").value(8900))
                .andExpect(jsonPath("$.products[0].stock").value(5))
                .andExpect(jsonPath("$.products[0].category").value("水具"))
                .andExpect(jsonPath("$.products[0].description").value(containsString("316不锈钢")))
                .andExpect(jsonPath("$.products[0].description").value(containsString("保温12小时")))
                .andExpect(jsonPath("$.products[0].images.length()").value(2))
                .andExpect(jsonPath("$.products[0].images[0]").value("https://cdn.example.com/uploads/a.png"))
                .andExpect(jsonPath("$.products[0].images[1]").value("https://cdn.example.com/uploads/b.png"))
                .andExpect(jsonPath("$.products[0].attributes").isEmpty())
                .andExpect(jsonPath("$.products[0].created_at").value(endsWith("Z")))
                .andExpect(jsonPath("$.products[0].updated_at").value(endsWith("Z")));
    }

    /** 用例 4：只返回在售且 stock>0；下架与 stock=0 不计入 total。 */
    @Test
    void 只返回在售且有库存的商品() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 11, 19, 10, 0);
        createProduct("在售有库存", "d", "", "10.00", 3, Product.Status.ON_SALE, base);
        createProduct("在售零库存", "d", "", "10.00", 0, Product.Status.ON_SALE, base.plusMinutes(1));
        createProduct("已下架有库存", "d", "", "10.00", 9, Product.Status.OFF_SHELF, base.plusMinutes(2));

        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.products.length()").value(1))
                .andExpect(jsonPath("$.products[0].name").value("在售有库存"));
    }

    /** 用例 5：page/size 非法值 → 400 INVALID_PARAMS，param 指向 $.page / $.size。 */
    @Test
    void 分页参数非法被拒() throws Exception {
        String[] badQueries = {
                "page=abc", "page=0", "page=-1",
                "size=abc", "size=0", "size=101"
        };
        for (String query : badQueries) {
            String expectedParam = query.startsWith("page") ? "$.page" : "$.size";
            mockMvc.perform(get("/api/agent/feed?" + query)
                            .header("Authorization", AUTH).header("API-Version", VERSION))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMS"))
                    .andExpect(jsonPath("$.param").value(expectedParam));
        }
    }

    /** 用例 6：page 超过末页 → 200，products 为空数组，total 仍返回总数。 */
    @Test
    void 超末页返回空列表() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 11, 19, 10, 0);
        for (int i = 0; i < 3; i++) {
            createProduct("商品" + i, "d", "", "1.00", 1, Product.Status.ON_SALE, base.plusMinutes(i));
        }
        mockMvc.perform(get("/api/agent/feed?page=99&size=2")
                        .header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(99))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.products").isEmpty());
    }

    /** 用例 7：分页与倒序——12 件商品按 createdAt 倒序，每页 5 条。 */
    @Test
    void 分页与倒序() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 11, 19, 10, 0);
        for (int i = 0; i < 12; i++) {
            createProduct("分页商品" + i, "d", "", "2.00", 1, Product.Status.ON_SALE, base.plusMinutes(i));
        }
        mockMvc.perform(get("/api/agent/feed?page=1&size=5")
                        .header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(12))
                .andExpect(jsonPath("$.products.length()").value(5))
                .andExpect(jsonPath("$.products[0].name").value("分页商品11"));
        mockMvc.perform(get("/api/agent/feed?page=3&size=5")
                        .header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.products.length()").value(2))
                .andExpect(jsonPath("$.products[0].name").value("分页商品1"))
                .andExpect(jsonPath("$.products[1].name").value("分页商品0"));
    }

    /** 用例 8：没有 ProductImage 时回退旧单图字段 Product.image。 */
    @Test
    void 图片回退旧单图字段() throws Exception {
        Product product = createProduct("旧单图商品", "d", "", "5.00", 1, Product.Status.ON_SALE,
                LocalDateTime.of(2026, 11, 19, 10, 0));
        product.setImage("legacy.png");
        productRepository.save(product);

        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.products[0].images.length()").value(1))
                .andExpect(jsonPath("$.products[0].images[0]").value("https://cdn.example.com/uploads/legacy.png"));
    }

    /** 用例 9（L5-2）：变体拆独立 Product 行——独立 id/价格/库存，描述属性解析为 attributes。 */
    @Test
    void 变体商品独立id与属性() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 11, 19, 10, 0);
        Product black = createProduct("不锈钢保温杯 500ml 黑色", "颜色：黑色；容量：500ml；材质：316不锈钢",
                "", "89.00", 5, Product.Status.ON_SALE, base);
        Product white = createProduct("不锈钢保温杯 500ml 白色", "颜色：白色；容量：500ml；材质：316不锈钢",
                "", "99.00", 1, Product.Status.ON_SALE, base.plusMinutes(1));

        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.products[0].id").value("P-" + white.getId()))
                .andExpect(jsonPath("$.products[0].name").value("不锈钢保温杯 500ml 白色"))
                .andExpect(jsonPath("$.products[0].price").value(9900))
                .andExpect(jsonPath("$.products[0].stock").value(1))
                .andExpect(jsonPath("$.products[0].attributes['颜色']").value("白色"))
                .andExpect(jsonPath("$.products[0].attributes['容量']").value("500ml"))
                .andExpect(jsonPath("$.products[0].attributes['材质']").value("316不锈钢"))
                .andExpect(jsonPath("$.products[1].id").value("P-" + black.getId()))
                .andExpect(jsonPath("$.products[1].price").value(8900))
                .andExpect(jsonPath("$.products[1].stock").value(5));
    }

    /** 用例 10（L5-2）：定制商品照常进 feed，description/attributes 标注「需回 Web 端下单」。 */
    @Test
    void 定制商品标注需回Web端下单() throws Exception {
        Product marked = createProduct("陶瓷马克杯（定制）", "支持刻字定制；需回 Web 端下单",
                "", "39.00", 3, Product.Status.ON_SALE, LocalDateTime.of(2026, 11, 19, 10, 0));
        Product flagged = createProduct("陶瓷马克杯（刻字）", "支持刻字；定制：是",
                "", "49.00", 2, Product.Status.ON_SALE, LocalDateTime.of(2026, 11, 19, 10, 1));

        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.products[0].id").value("P-" + flagged.getId()))
                .andExpect(jsonPath("$.products[0].description").value(containsString("需回 Web 端下单")))
                .andExpect(jsonPath("$.products[0].attributes['定制']").value("是"))
                .andExpect(jsonPath("$.products[0].attributes['下单方式']").value("需回 Web 端下单"))
                .andExpect(jsonPath("$.products[1].id").value("P-" + marked.getId()))
                .andExpect(jsonPath("$.products[1].description").value(containsString("需回 Web 端下单")))
                .andExpect(jsonPath("$.products[1].attributes['下单方式']").value("需回 Web 端下单"));
    }

    /** 用例 11（L5-2）：名称含「定制」但描述未写「定制：是」时，feed 仍自动标注「需回 Web 端下单」。 */
    @Test
    void 名称含定制也标注需回Web端下单() throws Exception {
        createProduct("陶瓷马克杯 350ml（定制刻字）",
                "材质：陶瓷；容量：350ml；支持刻字（8字以内，加3天工期）",
                "", "39.00", 3, Product.Status.ON_SALE, LocalDateTime.of(2026, 11, 19, 10, 0));

        mockMvc.perform(get("/api/agent/feed").header("Authorization", AUTH).header("API-Version", VERSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.products[0].name").value("陶瓷马克杯 350ml（定制刻字）"))
                .andExpect(jsonPath("$.products[0].description").value(containsString("需回 Web 端下单")))
                .andExpect(jsonPath("$.products[0].attributes['材质']").value("陶瓷"))
                .andExpect(jsonPath("$.products[0].attributes['容量']").value("350ml"))
                .andExpect(jsonPath("$.products[0].attributes['下单方式']").value("需回 Web 端下单"));
    }

    // ---------- 辅助 ----------

    private Product createProduct(String name, String description, String richDescription,
                                  String price, int stock, Product.Status status, LocalDateTime createdAt) {
        Product product = new Product();
        product.setName(name);
        product.setDescription(description);
        product.setRichDescription(richDescription);
        product.setPrice(new BigDecimal(price));
        product.setStock(stock);
        product.setCategoryId(categoryId);
        product.setStatus(status);
        product.setCreatedAt(createdAt);
        return productRepository.save(product);
    }

    private void newImage(Long productId, String filename, int sortOrder) {
        ProductImage image = new ProductImage();
        image.setProductId(productId);
        image.setFilename(filename);
        image.setSortOrder(sortOrder);
        productImageRepository.save(image);
    }
}
