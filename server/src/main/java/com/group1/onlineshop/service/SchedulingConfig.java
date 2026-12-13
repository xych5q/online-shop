package com.group1.onlineshop.service;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 迭代 4 W4-3：启用定时任务，用于待支付超时自动取消。 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
