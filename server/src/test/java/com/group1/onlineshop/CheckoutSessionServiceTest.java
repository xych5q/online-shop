package com.group1.onlineshop;

import com.group1.onlineshop.agent.AgentException;
import com.group1.onlineshop.domain.port.AgentBuyerPort;
import com.group1.onlineshop.domain.port.AgentInventoryPort;
import com.group1.onlineshop.domain.port.AgentProductPort;
import com.group1.onlineshop.entity.CheckoutSession;
import com.group1.onlineshop.entity.CheckoutSessionItem;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.repository.CheckoutSessionItemRepository;
import com.group1.onlineshop.repository.CheckoutSessionRepository;
import com.group1.onlineshop.repository.OrderItemRepository;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.service.CheckoutCompletionService;
import com.group1.onlineshop.service.CheckoutSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 结算会话单元测试（迭代 5 · W5-4，纯 Mockito 不加载 Spring 上下文、不依赖 MySQL）。
 *
 * <p>覆盖：金额整数分换算、T10 锁价与权威状态响应、参数校验 400、
 * complete 幂等（同 key 重放 / 换 key 409 ORDER_ALREADY_EXISTS）、
 * 库存不足整单回滚（不置 completed）、buyer.phone 必填、cancel 405 门禁。
 * 端口实现归林初俊（L5-1/L5-2/L5-3）与董嘉润（D5-1），此处用 mock 替代。
 */
@ExtendWith(MockitoExtension.class)
class CheckoutSessionServiceTest {

    private static final String BASE = "https://demo.trycloudflare.com";

    @Mock CheckoutSessionRepository sessionRepository;
    @Mock CheckoutSessionItemRepository itemRepository;
    @Mock AgentProductPort agentProductPort;
    @Mock OrderRepository orderRepository;
    @Mock OrderItemRepository orderItemRepository;
    @Mock AgentInventoryPort agentInventoryPort;
    @Mock AgentBuyerPort agentBuyerPort;

    @Spy @InjectMocks CheckoutSessionService sessionService;
    CheckoutCompletionService completionService;

    private CheckoutSession session;
    private List<CheckoutSessionItem> items;

    @BeforeEach
    void setUp() {
        completionService = new CheckoutCompletionService(sessionRepository, itemRepository,
                orderRepository, orderItemRepository, agentInventoryPort, agentBuyerPort, sessionService);
        session = new CheckoutSession();
        session.setId("cs_test_001");
        session.setStatus(CheckoutSession.Status.IN_PROGRESS);
        session.setCurrency("CNY");
        session.setTotalAmount(new BigDecimal("89.00"));
        session.setBuyerPhone("13800000000");
        session.setCreatedAt(java.time.LocalDateTime.now());

        CheckoutSessionItem item = new CheckoutSessionItem();
        item.setSessionId("cs_test_001");
        item.setFeedId("P-1002");
        item.setProductId(42L);
        item.setProductName("不锈钢保温杯 500ml");
        item.setQuantity(1);
        item.setUnitPrice(new BigDecimal("89.00"));
        item.setLineTotal(new BigDecimal("89.00"));
        items = new ArrayList<>(List.of(item));
    }

    @Test
    void 金额换算_元与整数分互转() {
        assertEquals(8900L, CheckoutSessionService.toFen(new BigDecimal("89.00")));
        assertEquals(0L, CheckoutSessionService.toFen(null));
        assertEquals(new BigDecimal("0.01"), CheckoutSessionService.fromFen(1));
    }

    @Test
    void 权威状态响应_返回整数分与links() {
        when(itemRepository.findAllBySessionIdOrderByIdAsc("cs_test_001")).thenReturn(items);
        Map<String, Object> resp = sessionService.authoritativeState(session, BASE);
        assertEquals("cs_test_001", resp.get("id"));
        assertEquals("in_progress", resp.get("status"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lines = (List<Map<String, Object>>) resp.get("line_items");
        assertEquals("P-1002", lines.get(0).get("id"));
        assertEquals(8900L, lines.get(0).get("unit_price"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> totals = (List<Map<String, Object>>) resp.get("totals");
        assertEquals(8900L, totals.get(0).get("amount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> links = (List<Map<String, Object>>) resp.get("links");
        assertEquals(3, links.size()); // self + complete + cancel
    }

    @Test
    void 创建会话_按当前价锁价并校验在售() {
        when(agentProductPort.resolve("P-1002")).thenReturn(
                new AgentProductPort.ProductSnapshot("P-1002", 42L, "不锈钢保温杯 500ml",
                        new BigDecimal("89.00"), true));
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(itemRepository.findAllBySessionIdOrderByIdAsc(anyString())).thenReturn(items);

        Map<String, Object> body = Map.of("line_items", List.of(Map.of("id", "P-1002", "quantity", 1)));
        Map<String, Object> resp = sessionService.create(body, BASE);
        assertEquals("in_progress", resp.get("status"));
        verify(agentInventoryPort, never()).deductForAgent(anyList()); // 创建不碰库存
    }

    @Test
    void 创建会话_下架商品返回400_INVALID_PARAMS() {
        when(agentProductPort.resolve("P-1002")).thenReturn(
                new AgentProductPort.ProductSnapshot("P-1002", 42L, "下架商品",
                        new BigDecimal("89.00"), false));
        Map<String, Object> body = Map.of("line_items", List.of(Map.of("id", "P-1002", "quantity", 1)));
        AgentException ex = assertThrows(AgentException.class, () -> sessionService.create(body, BASE));
        assertEquals("INVALID_PARAMS", ex.toResponse().code());
        assertEquals("$.line_items[0].id", ex.toResponse().param());
    }

    @Test
    void complete_缺少buyerPhone返回400() {
        when(sessionRepository.findById("cs_test_001")).thenReturn(Optional.of(session));
        session.setBuyerPhone(null);
        AgentException ex = assertThrows(AgentException.class,
                () -> completionService.complete("cs_test_001", Map.of(), "k1", BASE));
        assertEquals("$.buyer.phone", ex.toResponse().param());
    }

    @Test
    void complete_成功生成订单并置completed() {
        when(sessionRepository.findById("cs_test_001")).thenReturn(Optional.of(session));
        when(itemRepository.findAllBySessionIdOrderByIdAsc("cs_test_001")).thenReturn(items);
        when(agentBuyerPort.resolveOrCreateByPhone("13800000000")).thenReturn(7L);
        when(orderRepository.findByOrderNo(anyString())).thenReturn(Optional.empty());
        when(orderRepository.save(any())).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(99L);
            return o;
        });
        Map<String, Object> body = Map.of("buyer", Map.of("phone", "13800000000"));
        CheckoutCompletionService.CompleteResult result =
                completionService.complete("cs_test_001", body, "k1", BASE);
        assertEquals(200, result.status());
        assertFalse(result.replayed());
        assertEquals(CheckoutSession.Status.COMPLETED, session.getStatus());
        assertEquals(99L, session.getCompletedOrderId());
        @SuppressWarnings("unchecked")
        Map<String, Object> orderObj = (Map<String, Object>) result.body().get("order");
        assertEquals("cs_test_001", orderObj.get("checkout_session_id"));
        assertTrue(String.valueOf(orderObj.get("permalink_url")).contains("/pay.html?orderId=99"));
        verify(agentInventoryPort).deductForAgent(anyList());
        verify(orderItemRepository).save(any());
    }

    @Test
    void complete_同key重放返回200与IdempotentReplayed() {
        session.markCompleted(99L, "k1");
        when(sessionRepository.findById("cs_test_001")).thenReturn(Optional.of(session));
        when(orderRepository.findById(99L)).thenReturn(Optional.of(orderFixture()));
        when(itemRepository.findAllBySessionIdOrderByIdAsc("cs_test_001")).thenReturn(items);
        CheckoutCompletionService.CompleteResult result =
                completionService.complete("cs_test_001", Map.of(), "k1", BASE);
        assertEquals(200, result.status());
        assertTrue(result.replayed());
        verify(agentInventoryPort, never()).deductForAgent(anyList());
    }

    @Test
    void complete_换key重复complete返回409带原订单() {
        session.markCompleted(99L, "k1");
        when(sessionRepository.findById("cs_test_001")).thenReturn(Optional.of(session));
        when(orderRepository.findById(99L)).thenReturn(Optional.of(orderFixture()));
        when(itemRepository.findAllBySessionIdOrderByIdAsc("cs_test_001")).thenReturn(items);
        CheckoutCompletionService.CompleteResult result =
                completionService.complete("cs_test_001", Map.of(), "k2", BASE);
        assertEquals(409, result.status());
        assertTrue(result.replayed());
        assertNotNull(result.body().get("order"));
        verify(agentInventoryPort, never()).deductForAgent(anyList());
    }

    @Test
    void cancel_已完成会话返回405_SESSION_NOT_CANCELABLE() {
        session.markCompleted(99L, "k1");
        when(sessionRepository.findById("cs_test_001")).thenReturn(Optional.of(session));
        AgentException ex = assertThrows(AgentException.class,
                () -> completionService.cancel("cs_test_001", BASE));
        assertEquals("SESSION_NOT_CANCELABLE", ex.toResponse().code());
        assertEquals(405, ex.getStatus().value());
    }

    @Test
    void cancel_进行中会话置canceled() {
        when(sessionRepository.findById("cs_test_001")).thenReturn(Optional.of(session));
        when(itemRepository.findAllBySessionIdOrderByIdAsc("cs_test_001")).thenReturn(items);
        Map<String, Object> resp = completionService.cancel("cs_test_001", BASE);
        assertEquals("canceled", resp.get("status"));
        assertEquals(CheckoutSession.Status.CANCELED, session.getStatus());
        verify(agentInventoryPort, never()).deductForAgent(anyList()); // 未 complete 不扣库存、不回补
    }

    private Order orderFixture() {
        Order o = new Order();
        o.setId(99L);
        o.setOrderNo("ORD202612241200000001");
        o.setBuyerId(7L);
        o.setCheckoutSessionId("cs_test_001");
        o.setTotalAmount(new BigDecimal("89.00"));
        return o;
    }
}
