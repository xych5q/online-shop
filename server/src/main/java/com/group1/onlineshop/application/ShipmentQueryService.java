package com.group1.onlineshop.application;

import com.group1.onlineshop.application.view.ShipmentView;
import com.group1.onlineshop.domain.aggregate.Shipment;
import com.group1.onlineshop.domain.repository.ShipmentRepository;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.repository.OrderRepository;
import com.group1.onlineshop.service.BuyerService;
import com.group1.onlineshop.service.SellerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 物流查询应用服务（迭代 4 · L4-2；SRS §7 DDD 约定的 ShipmentQueryService + ShipmentView）。
 *
 * <p>只读：买家查自己的订单、商家查自己发出的订单；未发货返回「待发货」视图；
 * 已签收后轨迹保留可查（FR-L5）。写操作（改运单号、推进状态）仍归 {@code ShipmentService}。
 */
@Service
@RequiredArgsConstructor
public class ShipmentQueryService {

    private final ShipmentRepository shipmentRepository;
    private final OrderRepository orderRepository;
    private final SellerService sellerService;
    private final BuyerService buyerService;

    /** 商家查询某订单物流（未发货返回待发货视图） */
    @Transactional(readOnly = true)
    public Map<String, Object> sellerView(String token, long orderId) {
        sellerService.requireAuth(token);
        return view(orderId);
    }

    /** 买家查询自己的订单物流（未发货返回待发货视图） */
    @Transactional(readOnly = true)
    public Map<String, Object> buyerView(String token, long orderId) {
        Buyer buyer = buyerService.requireAuth(token);
        Order order = requireOrder(orderId);
        if (!order.getBuyerId().equals(buyer.getId())) {
            throw new BizException("无权查看该订单", 403);
        }
        return view(order);
    }

    /** 按订单组装物流视图（供写操作成功后回显；订单不存在 404） */
    @Transactional(readOnly = true)
    public Map<String, Object> view(long orderId) {
        return view(requireOrder(orderId));
    }

    private Map<String, Object> view(Order order) {
        ShipmentView view = shipmentRepository.findByOrderId(order.getId())
                .map(shipment -> ShipmentView.of(shipment, order.getOrderNo()))
                .orElseGet(() -> ShipmentView.unshipped(order.getId(), order.getOrderNo()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("shipment", view.toMap());
        return result;
    }

    private Order requireOrder(long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new BizException("订单不存在", 404));
    }
}
