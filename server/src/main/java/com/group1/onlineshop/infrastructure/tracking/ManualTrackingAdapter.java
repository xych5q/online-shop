package com.group1.onlineshop.infrastructure.tracking;

import com.group1.onlineshop.domain.port.TrackingPort;
import com.group1.onlineshop.domain.valueobject.Carrier;
import com.group1.onlineshop.domain.valueobject.TrackingNo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 人工运单适配器（迭代 4 · L4-1；本期不接真实快递接口，SRS FR-L3）。
 *
 * <p>卖家发货时手动录入快递公司与运单号，本适配器只登记日志；
 * 物流状态仍由卖家在后台手动更新（FR-L4）。后续接真实快递接口时替换本适配器即可。
 */
@Slf4j
@Component
public class ManualTrackingAdapter implements TrackingPort {

    @Override
    public void register(Carrier carrier, TrackingNo trackingNo) {
        log.info("[ManualTrackingAdapter] 人工录入运单：carrier={}, trackingNo={}",
                carrier == null ? null : carrier.label(),
                trackingNo == null ? null : trackingNo.value());
    }
}
