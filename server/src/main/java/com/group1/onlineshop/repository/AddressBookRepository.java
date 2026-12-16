package com.group1.onlineshop.repository;

import com.group1.onlineshop.entity.AddressBook;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 收货地址仓储（迭代 4 · D4-3）。
 *
 * <p>所有查询都带 {@code buyerId}：地址按账号隔离（FR-D3），只凭 id 查属于越权，
 * 由服务层统一翻译成 404「地址不存在」。
 */
public interface AddressBookRepository extends JpaRepository<AddressBook, Long> {

    /** 我的地址列表：默认地址排最前，其余按新建倒序 */
    List<AddressBook> findByBuyerIdOrderByDefaultAddressDescIdDesc(Long buyerId);

    /** 已保存数量：用于 10 个上限校验 */
    long countByBuyerId(Long buyerId);

    /** 当前默认地址（最多一条） */
    Optional<AddressBook> findFirstByBuyerIdAndDefaultAddressTrue(Long buyerId);

    /** 按 id + 归属查：越权时返回空，服务层抛 404 */
    Optional<AddressBook> findByIdAndBuyerId(Long id, Long buyerId);

    /** 最近新建的一条：新增第一个地址或删除默认后补默认时使用 */
    Optional<AddressBook> findFirstByBuyerIdOrderByIdDesc(Long buyerId);

    /** 删除某账号的全部地址（测试与注销清理用） */
    void deleteByBuyerId(Long buyerId);
}
