package com.group1.onlineshop.service;

import com.group1.onlineshop.application.ShipmentEventDispatcher;
import com.group1.onlineshop.domain.DomainException;
import com.group1.onlineshop.application.view.ShipmentView;
import com.group1.onlineshop.domain.aggregate.Shipment;
import com.group1.onlineshop.domain.event.ShipmentStatusChangedEvent;
import com.group1.onlineshop.domain.repository.ShipmentRepository;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.ShipmentStatus;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import com.group1.onlineshop.entity.Buyer;
import com.group1.onlineshop.entity.Order;
import com.group1.onlineshop.entity.Seller;
import com.group1.onlineshop.exception.BizException;
import com.group1.onlineshop.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 配送应用服务（迭代 4 · L4-1/L4-2/L4-3）。
 *
 * <p>职责：卖家修改运单号、推进物流四态、买家/商家查询物流；
 * 发货由订单域 A3 完成并发 {@code OrderShippedEvent}，本服务在独立事务消费事件创建 Shipment
 * （{@link #createFromShippedOrder}），不直接改订单状态。
 *
 * <p>事务边界：一个事务只改 Shipment 聚合；物流状态事件在保存后由
 * {@link ShipmentEventDispatcher} 以独立事务处理（SRS §7）。
 */
@Service
@RequiredArgsConstructor
public class ShipmentService {

    private final ShipmentRepository shipmentRepository;
    private final OrderRepository orderRepository;
    private final SellerService sellerService;
    private final BuyerService buyerService;
    private final ShipmentEventDispatcher eventDispatcher;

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

    /**
     * 卖家修改运单号：只能修改一次（FR-L3）。
     *
     * @throws BizException 订单未发货 / 运单号为空 / 已修改过
     */
    @Transactional
    public Map<String, Object> modifyTrackingNo(String token, long orderId, String trackingNo) {
        sellerService.requireAuth(token);
        Shipment shipment = requireShipment(orderId);
        if (trackingNo == null || trackingNo.isBlank()) {
            throw new BizException("运单号不能为空");
        }
        try {
            shipment.modifyTrackingNo(new TrackingNo(trackingNo.trim()));
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
        shipmentRepository.save(shipment);
        return view(orderId);
    }

    /**
     * 卖家推进物流状态：只能推进到下一状态，严格单向（FR-L4）。
     *
     * @throws BizException 订单未发货 / 状态值非法 / 跳级或回退
     */
    @Transactional
    public Map<String, Object> advanceStatus(String token, long orderId, String targetStatus) {
        Seller seller = sellerService.requireAuth(token);
        Shipment shipment = requireShipment(orderId);
        ShipmentStatus target = parseStatus(targetStatus);
        try {
            shipment.advanceTo(target, seller.getUsername());
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
        // 事件与状态变更一起产生；先 pull 再保存，保存后独立事务派发
        List<ShipmentStatusChangedEvent> events = shipment.pullEvents();
        shipmentRepository.save(shipment);
        events.forEach(eventDispatcher::handle);
        return view(orderId);
    }

    /**
     * 消费订单域 {@code OrderShippedEvent}：独立事务创建 Shipment（FR-L1）。
     *
     * <p>幂等：同一订单已有配送单则直接返回，避免事件重复消费。
     * 由订单域事件消费者调用；本期先留入口，待与王振涛确认事件类包路径与派发方式后接上。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void createFromShippedOrder(long orderId, Carrier carrier, TrackingNo trackingNo, String operator) {
        if (!orderRepository.existsById(orderId)) {
            throw new BizException("订单不存在", 404);
        }
        if (shipmentRepository.findByOrderId(orderId).isPresent()) {
            return; // 幂等：事件重复消费不重复建单
        }
        try {
            shipmentRepository.save(Shipment.create(orderId, carrier, trackingNo, operator));
        } catch (DomainException e) {
            throw new BizException(e.getMessage());
        }
    }

    /** 组装查询视图（订单不存在 404） */
    private Map<String, Object> view(long orderId) {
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

    private Shipment requireShipment(long orderId) {
        return shipmentRepository.findByOrderId(orderId)
                .orElseThrow(() -> new BizException("该订单尚未发货"));
    }

    private ShipmentStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            throw new BizException("请选择物流状态");
        }
        try {
            return ShipmentStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BizException("参数错误");
        }
    }
}
