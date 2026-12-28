package com.group1.onlineshop;

import com.group1.onlineshop.domain.port.PaymentPort;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.MemberLevel;
import com.group1.onlineshop.domain.valueobject.Money;
import com.group1.onlineshop.domain.valueobject.PaymentMethod;
import com.group1.onlineshop.domain.valueobject.PaymentRecord;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.exception.OrderStateException;
import com.group1.onlineshop.infrastructure.payment.MockPaymentAdapter;
import com.group1.onlineshop.service.OrderQueryService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 迭代 4 W4-8 可离线执行的领域断言：Order 聚合流转 + 模拟支付端口。
 *
 * <p>不依赖 Spring 上下文与 MySQL，直接验证状态机 v4 的守卫、事件字段、支付记录不存卡号、
 * 三渠道统一入口与原路退款金额一致。涉及数据库回补的断言由 Spring 测试在具备 MySQL 的环境执行。
 */
class OrderAggregateTest {

    private final MockPaymentAdapter paymentAdapter = new MockPaymentAdapter();

    private Order order(Order.Status status, String amount) {
        Order o = new Order();
        o.setId(1024L);
        o.setBuyerId(7L);
        o.setOrderNo("ORD-TEST-1024");
        o.setTotalAmount(new BigDecimal(amount));
        o.setStatus(status);
        o.setCreatedAt(LocalDateTime.now().minusHours(25));
        o.setReceiverName("张三");
        o.setReceiverPhone("13800000000");
        o.setReceiverProvince("浙江省");
        o.setReceiverCity("杭州市");
        o.setReceiverDetail("测试地址 1 号");
        return o;
    }

    private PaymentRecord paidRecord(PaymentMethod method, String amount) {
        return new PaymentRecord(method, "MOCK-" + method.name() + "-0001",
                LocalDateTime.of(2026, 12, 13, 10, 0), new Money(new BigDecimal(amount)));
    }

    @Test
    void 待支付转已支付写入渠道流水时间且发出事件() {
        Order o = order(Order.Status.PENDING_PAYMENT, "258.00");
        PaymentRecord record = paidRecord(PaymentMethod.ALIPAY, "258.00");

        o.pay(PaymentMethod.ALIPAY, record);

        assertEquals(Order.Status.PAID, o.getStatus());
        assertEquals("ALIPAY", o.getPaymentMethod());
        assertEquals(record.serialNo(), o.getPaymentSerialNo());
        assertEquals(record.paidAt(), o.getPaidAt());
        assertNull(o.getRefundSerialNo());
        List<Object> events = o.pullEvents();
        assertEquals(1, events.size());
        Order.OrderPaidEvent event = assertInstanceOf(Order.OrderPaidEvent.class, events.get(0));
        assertEquals(1024L, event.orderId());
        assertEquals(record, event.paymentRecord());
        assertTrue(o.pullEvents().isEmpty());
    }

    @Test
    void 重复支付和金额不一致被拒且不改状态() {
        Order o = order(Order.Status.PENDING_PAYMENT, "258.00");
        o.pay(PaymentMethod.WECHAT, paidRecord(PaymentMethod.WECHAT, "258.00"));

        assertThrows(OrderStateException.class,
                () -> o.pay(PaymentMethod.WECHAT, paidRecord(PaymentMethod.WECHAT, "258.00")));
        assertThrows(OrderStateException.class,
                () -> order(Order.Status.PENDING_PAYMENT, "100.00")
                        .pay(PaymentMethod.ALIPAY, paidRecord(PaymentMethod.ALIPAY, "99.00")));
        assertEquals(Order.Status.PAID, o.getStatus());
    }

    @Test
    void 模拟支付失败不改订单状态且可换渠道重试() {
        Order o = order(Order.Status.PENDING_PAYMENT, "258.00");
        PaymentPort.PaymentResult failed = paymentAdapter.pay(
                new Money(new BigDecimal("258.00")), PaymentMethod.BANK_CARD, true);

        assertFalse(failed.success());
        assertEquals("MOCK_PAYMENT_FAILED", failed.failureReason());
        assertEquals(Order.Status.PENDING_PAYMENT, o.getStatus());

        PaymentPort.PaymentResult ok = paymentAdapter.pay(
                new Money(new BigDecimal("258.00")), PaymentMethod.ALIPAY, false);
        assertTrue(ok.success());
        assertNotNull(ok.serialNo());
        assertNotNull(ok.paidAt());
        o.pay(PaymentMethod.ALIPAY, new PaymentRecord(PaymentMethod.ALIPAY,
                ok.serialNo(), ok.paidAt(), new Money(new BigDecimal("258.00"))));
        assertEquals(Order.Status.PAID, o.getStatus());
    }

    @Test
    void 三渠道统一入口且原路退款金额一致() {
        Money amount = new Money(new BigDecimal("88.00"));
        for (PaymentMethod method : PaymentMethod.values()) {
            PaymentPort.PaymentResult paid = paymentAdapter.pay(amount, method, false);
            PaymentRecord record = new PaymentRecord(method, paid.serialNo(), paid.paidAt(), amount);
            PaymentPort.RefundResult refund = paymentAdapter.refund(record, amount);
            assertTrue(refund.success());
            assertTrue(refund.serialNo().contains(method.name()), "退款按原渠道生成流水号");
            assertEquals(amount, record.amount());
        }
        PaymentPort.RefundResult wrong = paymentAdapter.refund(
                paidRecord(PaymentMethod.ALIPAY, "88.00"), new Money(new BigDecimal("87.00")));
        assertFalse(wrong.success());
    }

    @Test
    void 商家推进止于备货完成且A3发出订单发货事件() {
        Order o = order(Order.Status.PAID, "100.00");
        o.advanceTo(Order.Status.CONFIRMED);
        o.advanceTo(Order.Status.PREPARED);
        assertEquals(Order.Status.PREPARED, o.getStatus());

        o.ship(Carrier.SF, new TrackingNo("SF1234567890"));
        assertEquals(Order.Status.SHIPPING, o.getStatus());
        List<Object> events = o.pullEvents();
        assertEquals(1, events.size());
        Order.OrderShippedEvent event = assertInstanceOf(Order.OrderShippedEvent.class, events.get(0));
        assertEquals(1024L, event.orderId());
        assertEquals(Carrier.SF, event.carrier());
        assertEquals("SF1234567890", event.trackingNo().value());
        assertTrue(o.pullEvents().isEmpty(), "pull 后事件缓冲清空");
    }

    @Test
    void 客户取消窗口止于备货完成商家取消含开始发货() {
        for (Order.Status st : List.of(Order.Status.PLACED, Order.Status.PENDING_PAYMENT,
                Order.Status.PAID, Order.Status.CONFIRMED, Order.Status.PREPARED)) {
            Order o = order(st, "100.00");
            boolean paid = st == Order.Status.PAID || st == Order.Status.CONFIRMED || st == Order.Status.PREPARED;
            o.cancelByCustomer(paid ? "REFUND-1" : null);
            assertEquals(Order.Status.CANCELLED, o.getStatus(), "前五态客户可取消：" + st);
        }
        assertThrows(OrderStateException.class, () -> order(Order.Status.SHIPPING, "100.00")
                .cancelByCustomer(null));

        Order shipping = order(Order.Status.SHIPPING, "100.00");
        shipping.cancelBySeller("REFUND-2");
        assertEquals(Order.Status.CANCELLED, shipping.getStatus());
        assertEquals("REFUND-2", shipping.getRefundSerialNo());
    }

    @Test
    void 待支付超时是唯一系统自动取消场景已支付取消必须写退款流水() {
        Order pending = order(Order.Status.PENDING_PAYMENT, "100.00");
        pending.cancelOnPaymentTimeout();
        assertEquals(Order.Status.CANCELLED, pending.getStatus());
        assertNull(pending.getRefundSerialNo());

        assertThrows(OrderStateException.class, () -> order(Order.Status.PAID, "100.00")
                .cancelOnPaymentTimeout());
        assertThrows(OrderStateException.class, () -> order(Order.Status.PAID, "100.00")
                .cancelByCustomer(null));
    }

    @Test
    void 确认收货仅开始发货态且仅下单客户可触发() {
        Order o = order(Order.Status.SHIPPING, "100.00");
        o.confirmReceipt(7L);
        assertEquals(Order.Status.COMPLETED, o.getStatus());

        assertThrows(OrderStateException.class,
                () -> order(Order.Status.PAID, "100.00").confirmReceipt(7L));
        assertThrows(OrderStateException.class,
                () -> order(Order.Status.SHIPPING, "100.00").confirmReceipt(8L));
    }

    // ------------------------------------------------ 累计消费实时汇总（订单域只读口径 W4-4 追加）

    @Test
    void 累计消费只累加COMPLETED订单的实付金额() {
        Order c1 = order(Order.Status.COMPLETED, "258.00");
        Order c2 = order(Order.Status.COMPLETED, "100.00");
        Money spent = OrderQueryService.sumOf(List.of(c1, c2));
        assertEquals(new Money(new BigDecimal("358.00")), spent);
    }

    @Test
    void 累计消费排除非COMPLETED状态含取消与在途() {
        Order completed = order(Order.Status.COMPLETED, "88.00");
        List<Order> mixed = List.of(
                completed,
                order(Order.Status.PAID, "500.00"),
                order(Order.Status.SHIPPING, "400.00"),
                order(Order.Status.PREPARED, "300.00"),
                order(Order.Status.PLACED, "200.00"),
                order(Order.Status.PENDING_PAYMENT, "100.00"));
        assertEquals(new Money(new BigDecimal("88.00")), OrderQueryService.sumOf(mixed));

        Order cancelled = order(Order.Status.CANCELLED, "999.00");
        assertEquals(new Money(new BigDecimal("88.00")),
                OrderQueryService.sumOf(List.of(completed, cancelled)));
    }

    @Test
    void 累计消费无订单与空集合返回零且不返回null() {
        assertEquals(Money.ZERO, OrderQueryService.sumOf(List.of()));
        assertEquals(Money.ZERO, OrderQueryService.sumOf(null));
        assertNotNull(OrderQueryService.sumOf(null));
    }

    @Test
    void 累计消费按totalAmount口径与运费折扣字段无关() {
        // totalAmount 已是实付（含运费−折扣）；sumOf 应只认它，不读 shippingFee/discountAmount
        Order o = order(Order.Status.COMPLETED, "105.50");
        o.setShippingFee(new BigDecimal("8.00"));
        o.setDiscountAmount(new BigDecimal("10.00"));
        assertEquals(new Money(new BigDecimal("105.50")), OrderQueryService.sumOf(List.of(o)));
    }

    @Test
    void 累计消费结果可直接喂给会员等级判定门槛() {
        Order gold = order(Order.Status.COMPLETED, "5000.00");
        Order silver = order(Order.Status.COMPLETED, "1000.00");
        assertEquals(MemberLevel.Level.GOLD,
                MemberLevel.fromTotalSpent(OrderQueryService.sumOf(List.of(gold))).level());
        assertEquals(MemberLevel.Level.SILVER,
                MemberLevel.fromTotalSpent(OrderQueryService.sumOf(List.of(silver))).level());
    }
}
