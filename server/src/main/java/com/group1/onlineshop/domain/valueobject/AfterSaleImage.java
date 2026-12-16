package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.util.Base64;
import java.util.Locale;

/**
 * 售后凭证图片值对象（FR-A2）。
 *
 * <p>每张不超过 2MB，仅 JPG/PNG。前端当前提交的是文件名，无法在服务端核对真实字节；
 * 若提交 data URL，则校验 MIME 与解码后大小；纯文件名按扩展名校验。
 */
public final class AfterSaleImage {

    /** 单张售后图片上限：2MB */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    private final String value;

    private AfterSaleImage(String value) {
        this.value = value;
    }

    public static AfterSaleImage of(String value) {
        if (value == null || value.isBlank()) {
            throw new DomainException("图片地址不能为空");
        }
        String v = value.trim();
        if (v.startsWith("data:")) {
            validateDataUrl(v);
        } else {
            String lower = v.toLowerCase(Locale.ROOT);
            if (!(lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png"))) {
                throw new DomainException("仅支持 JPG/PNG 图片");
            }
        }
        return new AfterSaleImage(v);
    }

    private static void validateDataUrl(String v) {
        int comma = v.indexOf(',');
        if (comma < 0) {
            throw new DomainException("图片数据格式不正确");
        }
        String meta = v.substring(5, comma).toLowerCase(Locale.ROOT);
        if (!(meta.startsWith("image/jpeg") || meta.startsWith("image/jpg") || meta.startsWith("image/png"))
                || !meta.endsWith(";base64")) {
            throw new DomainException("仅支持 JPG/PNG 图片");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(v.substring(comma + 1));
            if (bytes.length == 0) {
                throw new DomainException("图片内容不能为空");
            }
            if (bytes.length > MAX_BYTES) {
                throw new DomainException("单张图片不能超过 2MB");
            }
        } catch (IllegalArgumentException e) {
            throw new DomainException("图片数据格式不正确");
        }
    }

    public String value() {
        return value;
    }
}
