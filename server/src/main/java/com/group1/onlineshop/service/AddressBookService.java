package com.group1.onlineshop.service;

import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.domain.valueobject.Address;
import com.group1.onlineshop.entity.AddressBook;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.repository.AddressBookRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 收货地址簿服务（迭代 4 · D4-3，挑战需求 C 的 C.2.3 / C.2.4-3）。
 *
 * <p>本组裁定的四条硬口径（SRS v1.8 第 6 章、Wiki《接口设计（迭代 4）》第 5 节）：
 * <ol>
 *   <li><b>上限 10 个</b>：第 11 个 400「最多保存 10 个收货地址」</li>
 *   <li><b>至少保留 1 个</b>：删最后一个 400；删默认地址前必须先指定新默认，否则 400（FR-D13）</li>
 *   <li><b>唯一默认</b>：同一事务内「先清后置」，任何时刻最多一条</li>
 *   <li><b>快照</b>：下单只认 {@link #requireSnapshot(Buyer, Long)} 的返回值，不做关联查询</li>
 * </ol>
 *
 * <p>字段校验复用 C4-2 的值对象 {@link Address}（五个字段必填、详细地址上限），
 * 长度与手机号格式在本类补齐；{@link DomainException} 在此翻译成面向用户的
 * {@link BizException}（400），避免被全局处理器当 500 抛出。
 */
@Service
@RequiredArgsConstructor
public class AddressBookService {

    /** 每账号最多保存的地址条数（本组裁定，C.2.3「多个」的量化口径） */
    static final int MAX_ADDRESSES = 10;

    private static final int MAX_RECEIVER = 20;
    private static final int MAX_CITY = 20;
    private static final int MAX_DETAIL = 100;
    private static final int MAX_TAG = 10;

    private final AddressBookRepository addressBookRepository;
    private final BuyerService buyerService;

    // ---------------------------------------------------------------- 查询

    /** 我的地址列表：默认在前、其余新建在前。 */
    public Map<String, Object> list(String token) {
        Buyer buyer = buyerService.requireAuth(token);
        List<AddressBook> rows = addressBookRepository
                .findByBuyerIdOrderByDefaultAddressDescIdDesc(buyer.getId());
        List<Map<String, Object>> items = new ArrayList<>();
        for (AddressBook row : rows) {
            items.add(toView(row));
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", true);
        payload.put("total", items.size());
        payload.put("max", MAX_ADDRESSES);
        payload.put("items", items);
        return payload;
    }

    // ---------------------------------------------------------------- 新增 / 修改

    /** 新增地址：第一个地址自动成为默认；到达上限直接拦截。 */
    @Transactional
    public Map<String, Object> create(String token, Map<String, Object> body) {
        Buyer buyer = buyerService.requireAuth(token);
        long count = addressBookRepository.countByBuyerId(buyer.getId());
        if (count >= MAX_ADDRESSES) {
            throw new BizException("最多保存 " + MAX_ADDRESSES + " 个收货地址");
        }

        Address address = validate(body);
        AddressBook row = new AddressBook();
        row.setBuyerId(buyer.getId());
        apply(row, address, tag(body));
        // 第一个地址自动默认；否则尊重请求里的 defaultAddress
        boolean first = count == 0;
        boolean wantDefault = first || asBoolean(body.get("defaultAddress"));
        if (wantDefault) {
            clearDefault(buyer.getId());
        }
        row.setDefaultAddress(wantDefault);
        addressBookRepository.save(row);
        return single(row);
    }

    /** 修改地址：不允许改归属；改默认标记走本方法的 defaultAddress 字段或 {@link #setDefault}。 */
    @Transactional
    public Map<String, Object> update(String token, long id, Map<String, Object> body) {
        Buyer buyer = buyerService.requireAuth(token);
        AddressBook row = requireOwn(buyer.getId(), id);
        Address address = validate(body);
        apply(row, address, tag(body));

        if (asBoolean(body.get("defaultAddress"))) {
            clearDefault(buyer.getId());
            row.setDefaultAddress(Boolean.TRUE);
        }
        // 不允许把当前唯一默认取消成非默认（会让账号没有默认地址）
        if (Boolean.TRUE.equals(row.getDefaultAddress())
                && body.containsKey("defaultAddress")
                && !asBoolean(body.get("defaultAddress"))) {
            throw new BizException("至少保留一个默认地址，请改用「设为默认」切换到其它地址");
        }
        addressBookRepository.save(row);
        return single(row);
    }

    // ---------------------------------------------------------------- 删除 / 设默认

    /** 删除地址：最后一个不能删；默认地址要先改默认（FR-D13）。 */
    @Transactional
    public Map<String, Object> delete(String token, long id) {
        Buyer buyer = buyerService.requireAuth(token);
        AddressBook row = requireOwn(buyer.getId(), id);
        long count = addressBookRepository.countByBuyerId(buyer.getId());
        if (count <= 1) {
            throw new BizException("至少保留一个收货地址，最后一个不能删除");
        }
        if (Boolean.TRUE.equals(row.getDefaultAddress())) {
            throw new BizException("删除默认地址前请先把其它地址设为默认");
        }
        addressBookRepository.delete(row);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", true);
        payload.put("id", id);
        payload.put("total", count - 1);
        return payload;
    }

    /** 设为默认：同一事务内先清后置，保证唯一。 */
    @Transactional
    public Map<String, Object> setDefault(String token, long id) {
        Buyer buyer = buyerService.requireAuth(token);
        AddressBook row = requireOwn(buyer.getId(), id);
        clearDefault(buyer.getId());
        row.setDefaultAddress(Boolean.TRUE);
        addressBookRepository.save(row);
        return single(row);
    }

    // ---------------------------------------------------------------- 对外给下单用

    /**
     * 取下单要用的地址快照。
     *
     * <p>{@code addressId} 为空时返回 null，调用方退回旧口径（订单 location 记买家
     * 注册时的默认交易地点），保证迭代 3 的既有前端不改也能下单。
     */
    public Address requireSnapshot(Buyer buyer, Long addressId) {
        if (addressId == null) {
            return null;
        }
        AddressBook row = requireOwn(buyer.getId(), addressId);
        return new Address(row.getReceiver(), row.getPhone(), row.getProvince(),
                row.getCity(), row.getDetail());
    }

    // ---------------------------------------------------------------- 内部

    private AddressBook requireOwn(Long buyerId, long id) {
        return addressBookRepository.findByIdAndBuyerId(id, buyerId)
                .orElseThrow(() -> new BizException("地址不存在", 404));
    }

    private void clearDefault(Long buyerId) {
        addressBookRepository.findFirstByBuyerIdAndDefaultAddressTrue(buyerId)
                .ifPresent(current -> {
                    current.setDefaultAddress(Boolean.FALSE);
                    addressBookRepository.save(current);
                });
    }

    private void apply(AddressBook row, Address address, String tag) {
        row.setReceiver(address.receiver());
        row.setPhone(address.phone());
        row.setProvince(address.province());
        row.setCity(address.city());
        row.setDetail(address.detail());
        row.setTag(tag);
    }

    /**
     * 字段校验：先用 {@link Address} 保证五个字段齐全，再补长度与手机号格式。
     *
     * @throws BizException 400，文案直接给用户看
     */
    private Address validate(Map<String, Object> body) {
        String receiver = text(body.get("receiver"));
        String phone = text(body.get("phone"));
        String province = text(body.get("province"));
        String city = text(body.get("city"));
        String detail = text(body.get("detail"));

        if (receiver.length() > MAX_RECEIVER) {
            throw new BizException("收货人不能超过 " + MAX_RECEIVER + " 个字");
        }
        if (province.length() > MAX_CITY || city.length() > MAX_CITY) {
            throw new BizException("省/市不能超过 " + MAX_CITY + " 个字");
        }
        if (detail.length() > MAX_DETAIL) {
            throw new BizException("详细地址不能超过 " + MAX_DETAIL + " 个字");
        }
        if (!phone.isBlank() && !phone.matches("\\d{11}")) {
            throw new BizException("手机号必须是 11 位数字");
        }
        try {
            return new Address(receiver, phone, province, city, detail);
        } catch (DomainException e) {
            // 值对象只校验非空，文案形如「收货地址收货人不能为空」，直接透出
            throw new BizException(e.getMessage());
        }
    }

    private String tag(Map<String, Object> body) {
        String tag = text(body.get("tag"));
        if (tag.length() > MAX_TAG) {
            throw new BizException("标签不能超过 " + MAX_TAG + " 个字");
        }
        return tag.isBlank() ? null : tag;
    }

    private Map<String, Object> single(AddressBook row) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", true);
        payload.put("address", toView(row));
        return payload;
    }

    private Map<String, Object> toView(AddressBook row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.getId());
        item.put("receiver", row.getReceiver());
        item.put("phone", row.getPhone());
        item.put("province", row.getProvince());
        item.put("city", row.getCity());
        item.put("detail", row.getDetail());
        item.put("tag", row.getTag());
        item.put("defaultAddress", Boolean.TRUE.equals(row.getDefaultAddress()));
        item.put("fullText", new Address(row.getReceiver(), row.getPhone(), row.getProvince(),
                row.getCity(), row.getDetail()).fullText());
        return item;
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private boolean asBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        return "true".equalsIgnoreCase(text(value));
    }
}
