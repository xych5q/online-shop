package com.group1.onlineshop;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 交易流转测试 · W3-5 退役登记（迭代 3 挑战需求 B）。
 *
 * <p>迭代 2 的 13 条队列用例因被测对象删除而全部退役，去向按需求编号登记：
 * <ul>
 *   <li>B.1.1-2 / B.1.1-3：意向提交、排队、队列明细 → 购物车 + 订单域断言清单（OrderServiceTest / StockCouplingTest）</li>
 *   <li>B.1.1-8、B.1.2-4：队首自动进交易、交易结果标记 → 订单五状态推进（OrderServiceTest）</li>
 *   <li>B.1.3-3：售罄失效、失败处置 void / requeue → 订单取消与 CANCELLED 历史（OrderServiceTest）</li>
 * </ul>
 *
 * <p>保留断言：登录、发布校验等非队列能力的原断言不改动，仍由 BuyerApiTest / CatalogApiTest 覆盖。
 * 本类现只验证旧端点确已下线（404），历史用例见 tag {@code v0.2-iter2.1}。
 */
@SpringBootTest
@AutoConfigureMockMvc
class TradeFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void 意向与队列端点已全部下线() throws Exception {
        mockMvc.perform(post("/api/intents")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/seller/products/1/queue")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/seller/products/1/deal/result")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/seller/intents/1/dispose")).andExpect(status().isNotFound());
    }
}
