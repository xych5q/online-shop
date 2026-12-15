package com.group1.onlineshop.exception;

/**
 * 订单聚合非法流转异常（迭代 4 · W4-1 / DDD 约定）。
 *
 * <p>Order 聚合的业务方法只接受规定的当前状态；任何其他流转（跳级、回退、
 * 终态再推进、越权确认收货、已支付取消缺少退款流水号）都抛本异常，
 * 由应用服务转成 400 返回，不修改聚合状态。
 */
public class OrderStateException extends BizException {

    public OrderStateException(String message) {
        super(message, 400);
    }
}
