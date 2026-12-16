package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.util.ArrayList;
import java.util.List;

/**
 * 买家售后申请表单值对象（FR-A1/A2）。
 *
 * <p>客户只提交标题、描述、凭证图片；售后类型由商家受理时判定。
 */
public final class AfterSaleForm {

    public static final int MAX_TITLE_LENGTH = 30;
    public static final int MAX_DESCRIPTION_LENGTH = 200;
    public static final int MAX_IMAGES = 3;

    private final String title;
    private final String description;
    private final List<String> imageUrls;

    private AfterSaleForm(String title, String description, List<String> imageUrls) {
        this.title = title;
        this.description = description;
        this.imageUrls = imageUrls;
    }

    public static AfterSaleForm of(String title, String description, List<String> images) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) {
            throw new DomainException("售后标题不能为空");
        }
        if (t.length() > MAX_TITLE_LENGTH) {
            throw new DomainException("售后标题不能超过 30 个字");
        }
        String d = description == null ? "" : description.trim();
        if (d.isEmpty()) {
            throw new DomainException("问题描述不能为空");
        }
        if (d.length() > MAX_DESCRIPTION_LENGTH) {
            throw new DomainException("问题描述不能超过 200 个字");
        }
        List<String> list = new ArrayList<>();
        if (images != null) {
            for (String image : images) {
                if (image == null || image.isBlank()) {
                    continue;
                }
                list.add(AfterSaleImage.of(image).value());
            }
        }
        if (list.size() > MAX_IMAGES) {
            throw new DomainException("最多上传 3 张图片");
        }
        return new AfterSaleForm(t, d, List.copyOf(list));
    }

    public String title() {
        return title;
    }

    public String description() {
        return description;
    }

    public List<String> imageUrls() {
        return imageUrls;
    }
}
