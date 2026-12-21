package com.eda.delivery;

import com.eda.domain.model.ExternalChange;

/** 交付端口（V5 §12 DeliveryPort）。 MVP：交付后置，首期实现仅记录；未来实现 DirectSdkDelivery / RestDelivery / 消息出口。 */
public interface DeliveryPort {

    void deliver(ExternalChange change);
}
