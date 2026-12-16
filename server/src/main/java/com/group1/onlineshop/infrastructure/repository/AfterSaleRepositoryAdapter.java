package com.group1.onlineshop.infrastructure.repository;

import com.group1.onlineshop.domain.aggregate.AfterSale;
import com.group1.onlineshop.domain.repository.AfterSaleRepository;
import com.group1.onlineshop.domain.valueobject.AfterSaleResultType;
import com.group1.onlineshop.domain.valueobject.AfterSaleStatus;
import com.group1.onlineshop.infrastructure.persistence.AfterSalePO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 售后仓储实现（C4-2：接口在 domain、实现在 infrastructure）。
 */
@Repository
@RequiredArgsConstructor
public class AfterSaleRepositoryAdapter implements AfterSaleRepository {

    private final AfterSaleJpaRepository afterSaleJpaRepository;

    @Override
    public Optional<AfterSale> findById(Long id) {
        return afterSaleJpaRepository.findById(id).map(this::toDomain);
    }

    @Override
    @Transactional
    public AfterSale save(AfterSale afterSale) {
        AfterSalePO po = afterSale.id() == null
                ? new AfterSalePO()
                : afterSaleJpaRepository.findById(afterSale.id()).orElseGet(AfterSalePO::new);
        po.setAfterSaleNo(afterSale.afterSaleNo());
        po.setOrderId(afterSale.orderId());
        po.setOrderItemId(afterSale.orderItemId());
        po.setBuyerId(afterSale.buyerId());
        po.setTitle(afterSale.title());
        po.setDescription(afterSale.description());
        po.setImageUrls(String.join("\n", afterSale.imageUrls()));
        po.setStatus(afterSale.status().name());
        po.setResultType(afterSale.resultType() == null ? null : afterSale.resultType().name());
        po.setResult(afterSale.result());
        po.setAccepted(afterSale.accepted());
        po.setAcceptedAt(afterSale.acceptedAt());
        po.setAcceptedBy(afterSale.acceptedBy());
        po.setProcessedAt(afterSale.processedAt());
        po.setProcessedBy(afterSale.processedBy());
        po.setCreatedAt(afterSale.createdAt());
        po.setUpdatedAt(afterSale.updatedAt());
        return toDomain(afterSaleJpaRepository.saveAndFlush(po));
    }

    @Override
    public List<AfterSale> findAll() {
        return afterSaleJpaRepository.findAll().stream().map(this::toDomain).toList();
    }

    @Override
    public List<AfterSale> findByBuyerIdOrderByCreatedAtDesc(Long buyerId) {
        return afterSaleJpaRepository.findByBuyerIdOrderByCreatedAtDescIdDesc(buyerId)
                .stream().map(this::toDomain).toList();
    }

    @Override
    public List<AfterSale> findAllOrderByCreatedAtDesc() {
        return afterSaleJpaRepository.findAllByOrderByCreatedAtDescIdDesc()
                .stream().map(this::toDomain).toList();
    }

    @Override
    public List<AfterSale> findByOrderItemId(Long orderItemId) {
        return afterSaleJpaRepository.findByOrderItemIdOrderByCreatedAtDescIdDesc(orderItemId)
                .stream().map(this::toDomain).toList();
    }

    @Override
    public List<AfterSale> findByStatusOrderByCreatedAtDesc(AfterSaleStatus status) {
        return afterSaleJpaRepository.findByStatusOrderByCreatedAtDescIdDesc(status.name())
                .stream().map(this::toDomain).toList();
    }

    @Override
    public boolean existsByAfterSaleNo(String afterSaleNo) {
        return afterSaleJpaRepository.existsByAfterSaleNo(afterSaleNo);
    }

    @Override
    @Transactional
    public void delete(AfterSale afterSale) {
        if (afterSale.id() != null) {
            afterSaleJpaRepository.deleteById(afterSale.id());
        }
    }

    private AfterSale toDomain(AfterSalePO po) {
        List<String> images = po.getImageUrls() == null || po.getImageUrls().isBlank()
                ? List.of()
                : Arrays.stream(po.getImageUrls().split("\n"))
                .filter(s -> !s.isBlank()).toList();
        return AfterSale.reconstitute(
                po.getId(),
                po.getAfterSaleNo(),
                po.getOrderId(),
                po.getOrderItemId(),
                po.getBuyerId(),
                po.getTitle(),
                po.getDescription(),
                images,
                AfterSaleStatus.valueOf(po.getStatus()),
                po.getResultType() == null ? null : AfterSaleResultType.valueOf(po.getResultType()),
                po.getResult(),
                po.isAccepted(),
                po.getAcceptedAt(),
                po.getAcceptedBy(),
                po.getProcessedAt(),
                po.getProcessedBy(),
                po.getCreatedAt(),
                po.getUpdatedAt());
    }
}
