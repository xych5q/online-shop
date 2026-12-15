package com.group1.onlineshop.domain.port;

import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.TrackingNo;

/**
 * 物流运单端口（迭代 4 · L4-1，SRS FR-L3「预留对接端口但本期不接」）。
 *
 * <p>端口在 domain 层、实现在 infrastructure 层；本期只有 {@code ManualTrackingAdapter}
 * （卖家人工录入运单号，不调用外部快递接口），后续可替换为真实快递查询适配器。
 */
public interface TrackingPort {

    /** 登记/同步运单信息（本期人工录入，不接外部接口） */
    void register(Carrier carrier, TrackingNo trackingNo);
}
