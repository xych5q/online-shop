package com.group1.onlineshop.infrastructure.payment;

import com.group1.onlineshop.domain.port.PaymentPort;
import com.group1.onlineshop.domain.valueobject.Money;
import com.group1.onlineshop.domain.valueobject.PaymentMethod;
import com.group1.onlineshop.domain.valueobject.PaymentRecord;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 模拟支付适配器（迭代 4 · W4-2）。
 *
 * <p>不接真实资金渠道、不存卡号；三渠道只在流水号前缀上体现差异。
 * 支付成功生成流水号与支付时间；失败返回失败原因，订单保持待支付可重试、可换渠道。
 * 退款按原支付渠道生成独立退款流水号，不另建对账系统。
 */
@Component
public class MockPaymentAdapter implements PaymentPort {

    private static final DateTimeFormatter SERIAL_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    @Override
    public PaymentResult pay(Money amount, PaymentMethod method, boolean simulateFailure) {
        if (amount == null || method == null) {
            return PaymentResult.failure("支付金额或渠道不能为空");
        }
        if (simulateFailure) {
            return PaymentResult.failure("MOCK_PAYMENT_FAILED");
        }
        return PaymentResult.success(nextSerial(method.name()), LocalDateTime.now());
    }

    @Override
    public RefundResult refund(PaymentRecord original, Money amount) {
        if (original == null || amount == null) {
            return RefundResult.failure("原支付记录或退款金额不能为空");
        }
        if (!original.amount().equals(amount)) {
            return RefundResult.failure("退款金额与原支付金额不一致");
        }
        return RefundResult.success(nextSerial("REFUND-" + original.method().name()), LocalDateTime.now());
    }

    /**
     * 售后退款：允许按订单项部分退款，但不能超过原支付金额（D4-2）。
     * 原路退款的渠道规则与全额退款一致。
     */
    @Override
    public RefundResult refundPartial(PaymentRecord original, Money amount) {
        if (original == null || amount == null) {
            return RefundResult.failure("原支付记录或退款金额不能为空");
        }
        if (amount.amount().signum() <= 0) {
            return RefundResult.failure("退款金额必须大于 0");
        }
        if (amount.amount().compareTo(original.amount().amount()) > 0) {
            return RefundResult.failure("退款金额不能超过原支付金额");
        }
        return RefundResult.success(nextSerial("REFUND-" + original.method().name()), LocalDateTime.now());
    }

    private String nextSerial(String prefix) {
        return "MOCK-" + prefix + "-" + LocalDateTime.now().format(SERIAL_TIME)
                + "-" + ThreadLocalRandom.current().nextInt(1000, 10000);
    }
}
