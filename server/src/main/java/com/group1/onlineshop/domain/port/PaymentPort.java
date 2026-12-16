package com.group1.onlineshop.domain.port;

import com.group1.onlineshop.domain.valueobject.Money;
import com.group1.onlineshop.domain.valueobject.PaymentMethod;
import com.group1.onlineshop.domain.valueobject.PaymentRecord;

import java.time.LocalDateTime;

/**
 * 支付端口（迭代 4 · W4-2）。
 *
 * <p>三渠道（银行卡与信用卡、支付宝、微信）统一走这一个端口，调用方只传渠道值，
 * 不接真实资金渠道、不传卡号。{@code simulateFailure} 只用于模拟支付成功/失败两种演示结果，
 * 真实适配器可忽略；支付失败不改订单状态，可换渠道重试。
 */
public interface PaymentPort {

    /** 发起模拟支付。 */
    PaymentResult pay(Money amount, PaymentMethod method, boolean simulateFailure);

    /** 原路退款：按原支付记录渠道生成退款流水号，金额与原支付/售后口径一致。 */
    RefundResult refund(PaymentRecord original, Money amount);

    /**
     * 售后退款（D4-2）：按订单项实付金额原路部分退款。
     *
     * <p>amount 必须大于 0 且不超过原支付金额；不支持部分退款的适配器可沿用默认实现，
     * 由具体渠道适配器按自身能力覆盖。
     */
    default RefundResult refundPartial(PaymentRecord original, Money amount) {
        return refund(original, amount);
    }

    /** 支付结果：成功时 serialNo / paidAt 非空，失败时 failureReason 非空。 */
    record PaymentResult(boolean success, String serialNo, LocalDateTime paidAt, String failureReason) {
        public static PaymentResult success(String serialNo, LocalDateTime paidAt) {
            return new PaymentResult(true, serialNo, paidAt, null);
        }

        public static PaymentResult failure(String reason) {
            return new PaymentResult(false, null, null, reason);
        }
    }

    /** 退款结果：成功时 serialNo / refundedAt 非空。 */
    record RefundResult(boolean success, String serialNo, LocalDateTime refundedAt, String failureReason) {
        public static RefundResult success(String serialNo, LocalDateTime refundedAt) {
            return new RefundResult(true, serialNo, refundedAt, null);
        }

        public static RefundResult failure(String reason) {
            return new RefundResult(false, null, null, reason);
        }
    }
}
