package com.group1.onlineshop.domain.aggregate;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.valueobject.AfterSaleForm;
import com.group1.onlineshop.domain.valueobject.AfterSaleResultType;
import com.group1.onlineshop.domain.valueobject.AfterSaleStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 售后聚合根（迭代 4 · D4-2；SRS FR-A1~A6）。
 *
 * <p>一笔订单项同时只允许存在一条成功售后；被驳回后允许重新提交一次。
 * 状态三态：PENDING → COMPLETED / REJECTED。受理登记只记录商家已受理，
 * 不改变状态；最终由 recordResult / reject 收口。
 */
public class AfterSale {

    public static final int MAX_RESULT_LENGTH = 500;

    private final Long id;
    private final String afterSaleNo;
    private final Long orderId;
    private final Long orderItemId;
    private final Long buyerId;
    private final String title;
    private final String description;
    private final List<String> imageUrls;
    private AfterSaleStatus status;
    private AfterSaleResultType resultType;
    private String result;
    private boolean accepted;
    private LocalDateTime acceptedAt;
    private String acceptedBy;
    private LocalDateTime processedAt;
    private String processedBy;
    private final LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    private AfterSale(Long id, String afterSaleNo, Long orderId, Long orderItemId, Long buyerId,
                      String title, String description, List<String> imageUrls, AfterSaleStatus status,
                      AfterSaleResultType resultType, String result, boolean accepted,
                      LocalDateTime acceptedAt, String acceptedBy, LocalDateTime processedAt,
                      String processedBy, LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.id = id;
        this.afterSaleNo = afterSaleNo;
        this.orderId = orderId;
        this.orderItemId = orderItemId;
        this.buyerId = buyerId;
        this.title = title;
        this.description = description;
        this.imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
        this.status = status;
        this.resultType = resultType;
        this.result = result;
        this.accepted = accepted;
        this.acceptedAt = acceptedAt;
        this.acceptedBy = acceptedBy;
        this.processedAt = processedAt;
        this.processedBy = processedBy;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public static AfterSale create(String afterSaleNo, Long orderId, Long orderItemId, Long buyerId,
                                   AfterSaleForm form, LocalDateTime now) {
        if (afterSaleNo == null || afterSaleNo.isBlank()) {
            throw new DomainException("售后单号不能为空");
        }
        if (orderId == null || orderItemId == null || buyerId == null) {
            throw new DomainException("售后订单信息不能为空");
        }
        if (form == null) {
            throw new DomainException("售后申请不能为空");
        }
        if (now == null) {
            throw new DomainException("申请时间不能为空");
        }
        return new AfterSale(null, afterSaleNo, orderId, orderItemId, buyerId,
                form.title(), form.description(), form.imageUrls(), AfterSaleStatus.PENDING,
                null, null, false, null, null, null, null, now, now);
    }

    /** 仓储重建聚合（infrastructure 使用，不触发业务校验/副作用）。 */
    public static AfterSale reconstitute(Long id, String afterSaleNo, Long orderId, Long orderItemId,
                                         Long buyerId, String title, String description,
                                         List<String> imageUrls, AfterSaleStatus status,
                                         AfterSaleResultType resultType, String result, boolean accepted,
                                         LocalDateTime acceptedAt, String acceptedBy,
                                         LocalDateTime processedAt, String processedBy,
                                         LocalDateTime createdAt, LocalDateTime updatedAt) {
        return new AfterSale(id, afterSaleNo, orderId, orderItemId, buyerId, title, description,
                imageUrls, status, resultType, result, accepted, acceptedAt, acceptedBy,
                processedAt, processedBy, createdAt, updatedAt);
    }

    /**
     * 待处理且商家尚未受理时可撤回（C.3.2-4）；撤回由应用服务删除申请记录。
     */
    public void withdraw() {
        requirePending("当前售后申请不可撤回");
        if (accepted) {
            throw new DomainException("已受理的售后申请不可撤回");
        }
        this.updatedAt = LocalDateTime.now();
    }

    /** 商家受理登记：仅待处理可登记，不改变售后状态。 */
    public void accept(String operator, LocalDateTime now) {
        requirePending("当前售后申请不可受理");
        if (accepted) {
            throw new DomainException("售后申请已受理");
        }
        if (operator == null || operator.isBlank()) {
            throw new DomainException("受理人不能为空");
        }
        this.accepted = true;
        this.acceptedAt = now == null ? LocalDateTime.now() : now;
        this.acceptedBy = operator;
        this.updatedAt = this.acceptedAt;
    }

    /** 录入处理结果：PENDING → COMPLETED，结果文本永久保留。 */
    public void recordResult(AfterSaleResultType type, String conclusion,
                             String operator, LocalDateTime now) {
        requirePending("当前售后申请不可录入结果");
        if (type == null) {
            throw new DomainException("处理结果类型不能为空");
        }
        String text = requireText(conclusion, "处理结论不能为空", MAX_RESULT_LENGTH,
                "处理结论不能超过 500 个字");
        if (operator == null || operator.isBlank()) {
            throw new DomainException("处理人不能为空");
        }
        LocalDateTime time = now == null ? LocalDateTime.now() : now;
        if (!accepted) {
            this.accepted = true;
            this.acceptedAt = time;
            this.acceptedBy = operator;
        }
        this.resultType = type;
        this.result = text;
        this.status = AfterSaleStatus.COMPLETED;
        this.processedAt = time;
        this.processedBy = operator;
        this.updatedAt = time;
    }

    /** 驳回申请：PENDING → REJECTED，驳回必须填写原因。 */
    public void reject(String reason, String operator, LocalDateTime now) {
        requirePending("当前售后申请不可驳回");
        String text = requireText(reason, "驳回原因不能为空", MAX_RESULT_LENGTH,
                "驳回原因不能超过 500 个字");
        if (operator == null || operator.isBlank()) {
            throw new DomainException("处理人不能为空");
        }
        LocalDateTime time = now == null ? LocalDateTime.now() : now;
        this.result = text;
        this.status = AfterSaleStatus.REJECTED;
        this.processedAt = time;
        this.processedBy = operator;
        this.updatedAt = time;
    }

    private void requirePending(String message) {
        if (status != AfterSaleStatus.PENDING) {
            throw new DomainException(message);
        }
    }

    private static String requireText(String value, String emptyMessage, int max, String longMessage) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            throw new DomainException(emptyMessage);
        }
        if (text.length() > max) {
            throw new DomainException(longMessage);
        }
        return text;
    }

    public Long id() { return id; }
    public String afterSaleNo() { return afterSaleNo; }
    public Long orderId() { return orderId; }
    public Long orderItemId() { return orderItemId; }
    public Long buyerId() { return buyerId; }
    public String title() { return title; }
    public String description() { return description; }
    public List<String> imageUrls() { return imageUrls; }
    public AfterSaleStatus status() { return status; }
    public AfterSaleResultType resultType() { return resultType; }
    public String result() { return result; }
    public boolean accepted() { return accepted; }
    public LocalDateTime acceptedAt() { return acceptedAt; }
    public String acceptedBy() { return acceptedBy; }
    public LocalDateTime processedAt() { return processedAt; }
    public String processedBy() { return processedBy; }
    public LocalDateTime createdAt() { return createdAt; }
    public LocalDateTime updatedAt() { return updatedAt; }
}
