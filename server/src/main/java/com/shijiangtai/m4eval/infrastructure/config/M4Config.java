package com.shijiangtai.m4eval.infrastructure.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * M4 wiring. Timers are enabled here rather than in the shared application config so the module
 * owns its own scheduler. Interval properties live in {@code application.yml} as
 * {@code m4.eval.*} and fall back to the documented defaults via {@code @Scheduled} placeholders.
 */
@Configuration
@EnableScheduling
public class M4Config {

    private static final Logger log = LoggerFactory.getLogger(M4Config.class);

    public M4Config() {
        log.info("M4 评测调度已启用：任务派发、重试与对账由 m4.eval.* 配置驱动");
    }
}
