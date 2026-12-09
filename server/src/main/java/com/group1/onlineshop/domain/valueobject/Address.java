package com.group1.onlineshop.domain.valueobject;

import com.group1.onlineshop.domain.DomainException;

import java.util.Objects;

/**
 * 收货地址值对象（迭代 4 · C4-2 DDD 骨架；SRS FR-L2，DDD 约定第 7 章）。
 *
 * <p>下单时选定、整单共用，按地址快照绑定（FR-L2）；与默认交易地点并存。
 * 不可变、构造时校验必填项、无副作用。Order 实体以平铺列保存快照，
 * 业务层用本值对象承载地址，仓储映射在 infrastructure 层完成。
 */
public final class Address {

    private final String receiver;
    private final String phone;
    private final String province;
    private final String city;
    private final String detail;

    public Address(String receiver, String phone, String province, String city, String detail) {
        this.receiver = requireText(receiver, "收件人");
        this.phone = requireText(phone, "联系电话");
        this.province = requireText(province, "省份");
        this.city = requireText(city, "城市");
        this.detail = requireText(detail, "详细地址");
    }

    private static String requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new DomainException("收货地址" + label + "不能为空");
        }
        return value.trim();
    }

    public String receiver() { return receiver; }
    public String phone() { return phone; }
    public String province() { return province; }
    public String city() { return city; }
    public String detail() { return detail; }

    /** 拼接为单行展示文本 */
    public String fullText() {
        return province + city + detail + "（" + receiver + " " + phone + "）";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Address address)) return false;
        return receiver.equals(address.receiver) && phone.equals(address.phone)
                && province.equals(address.province) && city.equals(address.city)
                && detail.equals(address.detail);
    }

    @Override
    public int hashCode() {
        return Objects.hash(receiver, phone, province, city, detail);
    }

    @Override
    public String toString() {
        return fullText();
    }
}
