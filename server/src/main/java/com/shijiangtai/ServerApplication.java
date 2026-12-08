package com.shijiangtai;

import java.util.Arrays;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ServerApplication {

    private static final Logger log = LoggerFactory.getLogger(ServerApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(ServerApplication.class, args);
    }

    /** 启动完成时输出一次运行环境摘要，便于核对 profile 与端口；不打印任何凭据。 */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady(ApplicationReadyEvent event) {
        Environment environment = event.getApplicationContext().getEnvironment();
        String profiles = Arrays.toString(environment.getActiveProfiles());
        String port = environment.getProperty(
                "local.server.port", environment.getProperty("server.port", "8080"));
        log.info("应用启动完成 name={} profiles={} port={}",
                environment.getProperty("spring.application.name"), profiles, port);
    }
}
