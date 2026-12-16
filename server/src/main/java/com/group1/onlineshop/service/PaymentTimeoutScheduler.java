package com.group1.onlineshop.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 待支付超时自动取消定时任务（迭代 4 · W4-3）。
 *
 * <p>默认每 60 秒扫描一次；超时阈值由 {@code order.payment-timeout-hours} 配置，默认 24 小时。
 * 这是需求 C 引入模拟支付后唯一的系统自动取消场景，支付成功后不再触发。
 */
@Component
public class PaymentTimeoutScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentTimeoutScheduler.class);

    private final OrderService orderService;

    public PaymentTimeoutScheduler(OrderService orderService) {
        this.orderService = orderService;
    }

    @Scheduled(fixedDelayString = "${order.payment-timeout-check-ms:60000}", initialDelayString = "${order.payment-timeout-check-ms:60000}")
    public void cancelExpiredPendingOrders() {
        int cancelled = orderService.cancelTimedOutPayments();
        if (cancelled > 0) {
            log.info("待支付超时自动取消 {} 笔订单", cancelled);
        }
    }
}
