package com.shijiangtai.m9chat.infrastructure.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Registers the push-only M9 chat WebSocket. */
@Configuration
@EnableWebSocket
public class M9WebSocketConfig implements WebSocketConfigurer {

    private static final Logger log = LoggerFactory.getLogger(M9WebSocketConfig.class);
    public static final String CHAT_PATH = "/ws/v1/chat";

    private final ChatWebSocketHandler handler;
    private final ChatHandshakeInterceptor interceptor;

    public M9WebSocketConfig(
            ChatWebSocketHandler handler, ChatHandshakeInterceptor interceptor) {
        this.handler = handler;
        this.interceptor = interceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, CHAT_PATH)
                .addInterceptors(interceptor)
                .setAllowedOrigins("*");
        log.info("M9 聊天 WebSocket 已注册 path={} allowed_origins=*（发布前收紧）", CHAT_PATH);
    }
}
