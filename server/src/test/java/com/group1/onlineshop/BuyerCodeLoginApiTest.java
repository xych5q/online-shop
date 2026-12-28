package com.group1.onlineshop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.group1.onlineshop.entity.Buyer;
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

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 迭代 5 D5-2：手机号 + 验证码登录 HTTP 层测试（T17 与 D5-1 自动建号衔接）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class BuyerCodeLoginApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private BuyerRepository buyerRepository;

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

    @BeforeEach
    void cleanUp() {
        addressBookRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
        cartItemRepository.deleteAll();
        productRepository.deleteAll();
        buyerRepository.deleteAll();
    }

    @Test
    void 发送验证码返回六位演示码与有效期() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/buyers/send-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.phone").value("13900000001"))
                .andExpect(jsonPath("$.expiresInSeconds").value(300))
                .andReturn();

        String code = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("demoCode").asText();
        assertTrue(code.matches("\\d{6}"), "演示环境应返回 6 位数字验证码");
    }

    @Test
    void 验证码登录未注册手机号自动建号且再次登录复用账号() throws Exception {
        String phone = "13900000002";
        String firstCode = sendCode(phone);

        MvcResult first = mockMvc.perform(post("/api/buyers/login-by-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(phone, firstCode)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode firstJson = objectMapper.readTree(first.getResponse().getContentAsString());
        assertEquals(1, buyerRepository.count());
        Buyer buyer = buyerRepository.findAll().get(0);
        assertEquals(phone, buyer.getPhone());
        assertNotNull(buyer.getPasswordHash(), "自动建号应保留随机初始密码");
        assertEquals(buyer.getUsername(), firstJson.get("username").asText());
        assertTrue(!firstJson.get("token").asText().isBlank());

        String secondCode = sendCode(phone);
        MvcResult second = mockMvc.perform(post("/api/buyers/login-by-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(phone, secondCode)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode secondJson = objectMapper.readTree(second.getResponse().getContentAsString());
        assertEquals(firstJson.get("username").asText(), secondJson.get("username").asText());
        assertEquals(1, buyerRepository.count(), "同一手机号只能对应一个账号");
    }

    @Test
    void 错误验证码不消耗且成功后一次性失效() throws Exception {
        String phone = "13900000003";
        String code = sendCode(phone);
        String wrong = code.equals("000000") ? "000001" : "000000";

        mockMvc.perform(post("/api/buyers/login-by-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(phone, wrong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("验证码错误"));

        mockMvc.perform(post("/api/buyers/login-by-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(phone, code)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/buyers/login-by-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(phone, code)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("验证码错误或已失效，请重新获取"));
    }

    @Test
    void 用户名密码登录保留() throws Exception {
        String username = "pwd_login";
        String password = "abcd1234";
        String phone = "13900000004";
        Map<String, String> register = new LinkedHashMap<>();
        register.put("username", username);
        register.put("password", password);
        register.put("phone", phone);
        register.put("phoneConfirm", phone);
        mockMvc.perform(post("/api/buyers/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(register)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/buyers/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"pwd_login\",\"password\":\"abcd1234\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.username").value(username));
    }

    @Test
    void 空手机号与缺失验证码被拒() throws Exception {
        mockMvc.perform(post("/api/buyers/send-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("手机号不能为空"));

        mockMvc.perform(post("/api/buyers/login-by-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13900000005\",\"code\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("请输入验证码"));
    }

    private String sendCode(String phone) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/buyers/send-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("demoCode").asText();
    }

    private String loginBody(String phone, String code) {
        return "{\"phone\":\"" + phone + "\",\"code\":\"" + code + "\"}";
    }
}
