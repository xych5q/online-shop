package com.group1.onlineshop.exception;

/**
 * Agent+ 库存原子扣减失败异常（迭代 5 · L5-3，与 W5-2 契约）。
 *
 * <p>携带 W5-2 映射 ACP 错误对象所需的全部字段：
 * <ul>
 *   <li>{@code code = STOCK_NOT_ENOUGH} → 409，param 用 {@code $.line_items[i].quantity}</li>
 *   <li>{@code code = PRODUCT_NOT_FOUND} → 404，param 用 {@code $.line_items[i].id}</li>
 * </ul>
 * 异常在事务内抛出、不捕获吞掉，保证整单回滚；W5-2 在事务边界外（controller）捕获并映射成
 * {@code AgentException}。
 */
public class StockNotEnoughException extends BizException {

    public static final String CODE_STOCK_NOT_ENOUGH = "STOCK_NOT_ENOUGH";
    public static final String CODE_PRODUCT_NOT_FOUND = "PRODUCT_NOT_FOUND";

    private final String code;
    private final int lineIndex;
    private final long productId;
    private final int available;
    private final int requested;

    public StockNotEnoughException(String code, int lineIndex, long productId, int available, int requested) {
        super(messageOf(code, productId, available, requested),
                CODE_PRODUCT_NOT_FOUND.equals(code) ? 404 : 409);
        this.code = code;
        this.lineIndex = lineIndex;
        this.productId = productId;
        this.available = available;
        this.requested = requested;
    }

    public static StockNotEnoughException stockNotEnough(int lineIndex, long productId, int available, int requested) {
        return new StockNotEnoughException(CODE_STOCK_NOT_ENOUGH, lineIndex, productId, available, requested);
    }

    public static StockNotEnoughException productNotFound(int lineIndex, long productId, int requested) {
        return new StockNotEnoughException(CODE_PRODUCT_NOT_FOUND, lineIndex, productId, 0, requested);
    }

    private static String messageOf(String code, long productId, int available, int requested) {
        if (CODE_PRODUCT_NOT_FOUND.equals(code)) {
            return "商品不存在";
        }
        return "商品 " + productId + " 库存不足（可用 " + available + "，请求 " + requested + "）";
    }

    public String getCode() {
        return code;
    }

    /** 对应 ACP line_items 的原始下标（0 起） */
    public int getLineIndex() {
        return lineIndex;
    }

    public long getProductId() {
        return productId;
    }

    public int getAvailable() {
        return available;
    }

    public int getRequested() {
        return requested;
    }
}
