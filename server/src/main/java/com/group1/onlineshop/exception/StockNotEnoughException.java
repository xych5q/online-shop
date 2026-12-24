package com.group1.onlineshop.exception;

/**
 * 智能体下单库存不足/缺货异常（迭代 5 · Agent+ 阶段 3，L5-3 抛、W5-2 映射为 ACP 错误对象）。
 *
 * <p>继承 {@link BizException} 以保持 Web 端全局处理器兼容（Web 端不调用 deductForAgent）。
 * complete 在事务边界外（控制器层）捕获本异常并映射为 ACP 错误对象
 * {@code {type, code, message, param}}，HTTP 与 code 由 {@link #code()} 决定：
 * <ul>
 *   <li>{@code PRODUCT_NOT_FOUND} → 404，param = {@code $.line_items[i].id}</li>
 *   <li>{@code STOCK_NOT_ENOUGH} → 409，param = {@code $.line_items[i].quantity}</li>
 * </ul>
 *
 * @param code       ACP 错误码（PRODUCT_NOT_FOUND / STOCK_NOT_ENOUGH）
 * @param lineIndex  原始请求 line_items 下标（用于拼 param）
 * @param productId  缺货或不存在商品 id；商品不存在时可为 -1
 * @param available  当前可用库存；商品不存在时可为 0
 * @param requested  请求数量
 */
public class StockNotEnoughException extends BizException {

    private final String code;
    private final int lineIndex;
    private final long productId;
    private final int available;
    private final int requested;

    public StockNotEnoughException(String code, int lineIndex, long productId,
                                   int available, int requested, String message) {
        super(message, "PRODUCT_NOT_FOUND".equals(code) ? 404 : 409);
        this.code = code;
        this.lineIndex = lineIndex;
        this.productId = productId;
        this.available = available;
        this.requested = requested;
    }

    public String code() {
        return code;
    }

    public int lineIndex() {
        return lineIndex;
    }

    public long productId() {
        return productId;
    }

    public int available() {
        return available;
    }

    public int requested() {
        return requested;
    }
}
