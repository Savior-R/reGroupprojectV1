package com.shijiangtai.m4eval.infrastructure.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Internal M4 evaluation API used only by the Python worker (06 §9.3).
 *
 * <p>Runs ahead of the shared chains and is limited to {@code /internal/evaluations/**}.
 */
@Configuration
@EnableWebSecurity
public class M4InternalSecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(M4InternalSecurityConfig.class);

    @Bean
    @org.springframework.core.annotation.Order(0)
    public SecurityFilterChain m4InternalSecurityFilterChain(
            HttpSecurity http,
            @Value("${m4.service-token:${AI_SERVICE_TOKEN:dev-service-token}}")
            String serviceToken) throws Exception {
        if ("dev-service-token".equals(serviceToken)) {
            log.warn("M4 内部服务令牌使用开发默认值：生产环境必须配置 M4_SERVICE_TOKEN");
        } else {
            log.info("M4 内部评测接口已启用：/internal/evaluations/** 需要服务令牌");
        }
        http
                .securityMatcher("/internal/evaluations/**")
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .addFilterBefore(
                        new M4ServiceTokenFilter(serviceToken),
                        UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, exception) -> {
                            response.setStatus(401);
                            response.setContentType("application/json;charset=UTF-8");
                            response.getWriter().write(
                                    "{\"code\":\"UNAUTHORIZED\","
                                            + "\"message\":\"服务令牌无效\",\"details\":{}}");
                        }));
        return http.build();
    }
}
