package com.group1.onlineshop.infrastructure.agent;

import com.group1.onlineshop.agent.AgentException;
import com.group1.onlineshop.domain.port.AgentProductPort;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * 智能体商品解析端口适配器（迭代 5 · Agent+ 阶段 3，W5-1）。
 *
 * <p>衔接林初俊 L5-1/L5-2 的 {@link com.group1.onlineshop.service.AgentFeedService}：
 * feed 商品 id 编码为 {@code "P-" + product.id}（见 {@code AgentFeedService.toFeedProduct}），
 * 本适配器按同一编码把 ACP {@code line_items[].id} 解析为库内商品快照，供 W5-1 按 T10 锁价。
 * 只读当前价/名称/在售状态，不碰库存（§5.5）。
 */
@Component
@RequiredArgsConstructor
public class AgentFeedProductAdapter implements AgentProductPort {

    private static final String FEED_ID_PREFIX = "P-";

    private final ProductRepository productRepository;

    @Override
    @Transactional(readOnly = true)
    public ProductSnapshot resolve(String feedId) {
        Long productId = parseFeedId(feedId);
        Product product = productId == null ? null : productRepository.findById(productId).orElse(null);
        if (product == null) {
            throw AgentException.notFound("PRODUCT_NOT_FOUND", "商品不存在：" + feedId, "$.line_items[].id");
        }
        return new ProductSnapshot(
                FEED_ID_PREFIX + product.getId(),
                product.getId(),
                product.getName(),
                product.getPrice() == null ? BigDecimal.ZERO : product.getPrice(),
                product.getStatus() == Product.Status.ON_SALE);
    }

    /** 兼容 feed 标准 id「P-1002」与数字 id「1002」；其余视为不存在。 */
    private Long parseFeedId(String feedId) {
        if (feedId == null) {
            return null;
        }
        String raw = feedId.trim();
        if (raw.startsWith(FEED_ID_PREFIX)) {
            raw = raw.substring(FEED_ID_PREFIX.length());
        }
        try {
            long id = Long.parseLong(raw);
            return id > 0 ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
