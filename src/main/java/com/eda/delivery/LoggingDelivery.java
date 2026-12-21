package com.eda.delivery;

import com.eda.domain.enums.ChangeType;
import com.eda.domain.model.ExternalChange;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 首期交付实现：仅记录（M1 交付设计前的占位出口）。 保证引擎全链路（DIFFING→DELIVERING→SUCCEEDED）可跑通、可观测。 */
public class LoggingDelivery implements DeliveryPort {

    private static final Logger log = LoggerFactory.getLogger(LoggingDelivery.class);

    @Override
    public void deliver(ExternalChange change) {
        if (change.type() == ChangeType.DELETE) {
            log.info(
                    "[deliver] {} abs={} (deleted)",
                    change.type(),
                    change.resource().absoluteNumber());
        } else {
            log.info(
                    "[deliver] {} abs={} heading={}",
                    change.type(),
                    change.resource().absoluteNumber(),
                    change.resource().heading());
        }
    }
}
