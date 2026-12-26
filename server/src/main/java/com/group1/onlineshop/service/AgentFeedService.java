package com.group1.onlineshop.service;

import com.group1.onlineshop.entity.Category;
import com.group1.onlineshop.entity.Product;
import com.group1.onlineshop.entity.ProductImage;
import com.group1.onlineshop.repository.CategoryRepository;
import com.group1.onlineshop.repository.ProductImageRepository;
import com.group1.onlineshop.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Agent+ 阶段 1 商品 feed 查询服务（迭代 5 · L5-1）。
 *
 * <p>口径（设计文档 v1.2 §3.2 / 附录 B T3、T4、T7）：
 * <ul>
 *   <li>只返回「在售且 stock>0」的商品；售罄/下架不出现，total 只计符合条件的商品</li>
 *   <li>只做 page/size 分页，不做搜索/过滤</li>
 *   <li>price 为整数「分」；images 为公网 https URL；attributes 无值时返回 {}；时间 ISO 8601 UTC</li>
 *   <li>description 由简要描述与去标签后的富文本合并；category 取二级类别名，缺失回退「未分类」</li>
 * </ul>
 *
 * <p>L5-2 将在此基础上补：变体独立 id 的属性、定制商品「需回 Web 端下单」标注。
 */
@Service
@RequiredArgsConstructor
public class AgentFeedService {

    /** 未挂类别/类别不存在时的兜底显示值（T7 要求 category 必须填写） */
    private static final String DEFAULT_CATEGORY = "未分类";

    /** 描述里的结构化属性：中文键：值（如「颜色：黑色；容量：500ml」） */
    private static final Pattern ATTRIBUTE_PAIR = Pattern.compile(
            "([\\u4e00-\\u9fa5]{1,10})\\s*[:：=]\\s*([^;；,，\\n]+)");

    /** 定制商品标注文案（FR-L3 / L5-2：需回 Web 端下单） */
    private static final String CUSTOM_MARK = "需回 Web 端下单";

    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final CategoryRepository categoryRepository;

    /**
     * 图片公网前缀（J5-3 提供），如 https://<隧道域名>/images 或图床前缀；
     * 留空时只接受商品图片字段里已经存好的绝对 https URL（不拿 app.agent.base-url 拼）。
     */
    @Value("${app.agent.image-base-url:${AGENT_IMAGE_BASE_URL:}}")
    private String imageBaseUrl;

    /**
     * feed 分页查询。
     *
     * @param page 页码，从 1 起（调用方已校验）
     * @param size 每页条数，1~100（调用方已校验）
     */
    @Transactional(readOnly = true)
    public Map<String, Object> feed(int page, int size) {
        Specification<Product> onSaleWithStock = (root, query, cb) -> cb.and(
                cb.equal(root.get("status"), Product.Status.ON_SALE),
                cb.greaterThan(root.get("stock"), 0));
        Pageable pageable = PageRequest.of(page - 1, size,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Page<Product> result = productRepository.findAll(onSaleWithStock, pageable);

        Map<Long, String> categoryNames = categoryRepository.findAll().stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));

        List<Map<String, Object>> products = new ArrayList<>();
        for (Product product : result.getContent()) {
            products.add(toFeedProduct(product, categoryNames));
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("page", page);
        response.put("size", size);
        response.put("total", result.getTotalElements());
        response.put("products", products);
        return response;
    }

    private Map<String, Object> toFeedProduct(Product product, Map<Long, String> categoryNames) {
        // L5-2 映射规则：独立 Product 行即独立 SKU；结构化属性从描述里的「键：值」解析，
        // 定制商品在描述/属性里标注「需回 Web 端下单」（不新增实体字段）。
        Map<String, Object> attributes = parseAttributes(product);
        boolean custom = isCustomProduct(product, attributes);
        if (custom) {
            attributes.put("下单方式", CUSTOM_MARK);
        }

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", "P-" + product.getId());
        item.put("name", product.getName());
        item.put("price", toCents(product.getPrice()));
        item.put("stock", product.getStock() == null ? 0 : product.getStock());
        item.put("category", categoryNames.getOrDefault(product.getCategoryId(), DEFAULT_CATEGORY));
        item.put("description", buildDescription(product, custom));
        item.put("images", buildImages(product));
        item.put("attributes", attributes);
        item.put("created_at", toUtcIso(product.getCreatedAt()));
        LocalDateTime updated = product.getUpdatedAt() == null ? product.getCreatedAt() : product.getUpdatedAt();
        item.put("updated_at", toUtcIso(updated));
        return item;
    }

    /** 解析 description/richDescription 中的「中文键：值」为结构化 attributes */
    private Map<String, Object> parseAttributes(Product product) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        String text = product.getDescription() == null ? "" : product.getDescription();
        String rich = stripHtml(product.getRichDescription());
        String merged = text.isEmpty() ? rich : (rich.isEmpty() ? text : text + "；" + rich);
        Matcher matcher = ATTRIBUTE_PAIR.matcher(merged);
        while (matcher.find()) {
            String key = matcher.group(1).trim();
            String value = matcher.group(2).trim();
            if (!key.isEmpty() && !value.isEmpty()) {
                attributes.put(key, value);
            }
        }
        return attributes;
    }

    /**
     * 定制商品：名称或描述含「定制」/「需回 Web 端下单」，或属性里标了「定制：是 / true / 支持」。
     *
     * <p>名称含「定制」的兜底用于已录入商品未在描述写「定制：是」时也能正确标注。
     */
    private boolean isCustomProduct(Product product, Map<String, Object> attributes) {
        String text = (product.getDescription() == null ? "" : product.getDescription())
                + " " + stripHtml(product.getRichDescription())
                + " " + (product.getName() == null ? "" : product.getName());
        if (text.contains(CUSTOM_MARK) || text.contains("定制")) {
            return true;
        }
        Object customFlag = attributes.get("定制");
        if (customFlag == null) {
            return false;
        }
        String flag = String.valueOf(customFlag).trim();
        return "是".equals(flag) || "true".equalsIgnoreCase(flag) || "支持".equals(flag);
    }

    /** 元 → 整数分（89.00 → 8900；禁止浮点） */
    private long toCents(BigDecimal price) {
        if (price == null) {
            return 0L;
        }
        return price.multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    /** description：简要描述 + 去 HTML 标签后的富文本；定制商品确保带「需回 Web 端下单」标注 */
    private String buildDescription(Product product, boolean custom) {
        String brief = product.getDescription() == null ? "" : product.getDescription().trim();
        String rich = stripHtml(product.getRichDescription());
        String description;
        if (brief.isEmpty()) {
            description = rich;
        } else if (rich.isEmpty() || rich.equals(brief)) {
            description = brief;
        } else {
            description = brief + " " + rich;
        }
        if (description.isEmpty()) {
            description = product.getName() == null ? "" : product.getName();
        }
        if (custom && !description.contains(CUSTOM_MARK)) {
            description = description.isEmpty() ? CUSTOM_MARK : description + "（" + CUSTOM_MARK + "）";
        }
        return description;
    }

    private String stripHtml(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        return html.replaceAll("(?s)<[^>]*>", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    /**
     * images：ProductImage 按 sortOrder 升序，无则回退旧单图字段。
     * 绝对 https URL 原样返回；否则按 AGENT_IMAGE_BASE_URL（J5-3 提供的公网图片前缀）拼接；
     * 未配置前缀且不是绝对 URL 时不返回内网/相对地址（由自查表标出待补公网图片）。
     */
    private List<String> buildImages(Product product) {
        List<String> filenames = productImageRepository
                .findByProductIdOrderBySortOrderAscIdAsc(product.getId()).stream()
                .map(ProductImage::getFilename)
                .collect(Collectors.toList());
        if (filenames.isEmpty() && product.getImage() != null && !product.getImage().isBlank()) {
            filenames.add(product.getImage());
        }
        String base = imageBaseUrl == null ? "" : imageBaseUrl.trim().replaceAll("/+$", "");
        List<String> urls = new ArrayList<>();
        for (String filename : filenames) {
            if (filename == null || filename.isBlank()) {
                continue;
            }
            if (filename.startsWith("https://")) {
                urls.add(filename);
            } else if (!base.isEmpty()) {
                urls.add(base + "/" + filename);
            }
        }
        return urls;
    }

    private String toUtcIso(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        return DateTimeFormatter.ISO_INSTANT.format(
                time.atZone(ZoneId.systemDefault()).toInstant());
    }
}
