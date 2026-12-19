package com.shijiangtai.shared.infrastructure.security;

import com.shijiangtai.shared.infrastructure.web.TraceId;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * JWT 认证与公开路径白名单（02 §2.1、03 §3.3）。
 *
 * <ul>
 *   <li>{@code /api/**} stateless，Bearer JWT，HS256 与 {@code JwtTokenIssuer} 同一密钥
 *   <li>公开路径精确列举；邮箱 / 微信绑定、解绑**不**通配放行（01 实现设计 §5 明确要求）
 *   <li>{@code account_type} 映射为 {@code ROLE_STUDENT / ROLE_TEACHER / ROLE_ADMIN}
 *   <li>URL 级权限由 {@link PermissionAuthorizationManager} 按 {@code api_permissions} 表判定；
 *       M1 的 {@code /api/v1/auth/**} 与 {@code /api/v1/admin/**} 已接入，
 *       M2—M7 路径暂用「登录即可」，待各自 owner 核对权限种子后再切换
 * </ul>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    private static final String[] PUBLIC_POST = {
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/login/email",
            "/api/v1/auth/email/code",
            "/api/v1/auth/oauth/wechat/exchange",
            "/api/v1/auth/oauth/wechat/register",
    };

    private static final String[] PUBLIC_GET = {
            "/api/v1/auth/oauth/wechat/qr",
            "/api/v1/auth/oauth/wechat/callback",
            "/api/v1/auth/oauth/wechat/status",
            "/api/v1/public/**",
            "/actuator/health",
    };

    /**
     * 内部链路（02 §2.2）：只允许携带 {@code X-Internal-Token} 的调用，
     * 不经过 JWT 与 api_permissions；token 空则拒绝一切。
     *
     * <p>匹配范围为 {@code /internal/auth/**} 与 M10 的
     * {@code /internal/search/**}（重建索引）；{@code /internal/v1/*} 属于
     * Python AI 服务的路径，Java 在那些路径上只是客户端，不应拦截
     * （否则会挡住 IT 中模拟 Python 服务的 WS 处理器）。
     */
    @Bean
    @org.springframework.core.annotation.Order(1)
    public SecurityFilterChain internalSecurityFilterChain(
            HttpSecurity http, @Value("${m1.internal-token:}") String internalToken)
            throws Exception {
        if (internalToken == null || internalToken.isBlank()) {
            log.warn("M1 内部令牌未配置：/internal/auth/**、/internal/search/** 将拒绝所有请求（fail closed）");
        } else {
            log.info("M1 内部认证已启用：/internal/auth/**、/internal/search/** 需要 X-Internal-Token");
        }
        http
                .securityMatcher("/internal/auth/**", "/internal/search/**")
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 令牌已由 InternalTokenFilter 校验，此处放行
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .addFilterBefore(
                        new InternalTokenFilter(internalToken),
                        org.springframework.security.web.authentication
                                .UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        "UNAUTHORIZED", "内部令牌无效")));
        return http.build();
    }

    /**
     * WebSocket 握手（02 §2.3）：不走 auth_request，也不走 JWT 过滤器，
     * 由握手阶段自行 {@code GETDEL} 校验一次性 ticket，因此这里放行。
     *
     * <p>若缺少本链，{@code /ws/**} 会落进 Spring 默认安全链而被要求认证，
     * 表现为 websocket 握手 401。
     */
    @Bean
    @org.springframework.core.annotation.Order(3)
    public SecurityFilterChain webSocketSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/ws/**")
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @org.springframework.core.annotation.Order(2)
    public SecurityFilterChain apiSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            PermissionAuthorizationManager permissionManager,
            org.springframework.beans.factory.ObjectProvider<TestHeaderAuthFilter> testFilter)
            throws Exception {
        http
                .securityMatcher("/api/**", "/actuator/**")
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // 公开白名单：不进 api_permissions（02 §4.1.1 明确要求）
                        .requestMatchers(HttpMethod.POST, PUBLIC_POST).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET).permitAll()
                        .requestMatchers("/actuator/**").permitAll()
                        // M1 范围启用表驱动授权（RBAC）
                        .requestMatchers("/api/v1/admin/**").access(permissionManager)
                        .requestMatchers("/api/v1/system/**").access(permissionManager)
                        .requestMatchers("/api/v1/auth/**").access(permissionManager)
                        .requestMatchers("/api/v1/chat/**", "/api/v1/notifications/**")
                                .access(permissionManager)
                        .requestMatchers("/api/v1/search/**").access(permissionManager)
                        // 系统管理员只管系统功能（/api/v1/system/** 与本人认证），
                        // 不能通过已登录身份访问学校业务 API（M2—M7 暂用登录即可的路径）。
                        .requestMatchers("/api/v1/**").access((authentication, context) ->
                                new org.springframework.security.authorization.AuthorizationDecision(
                                        !isSystemAdminOnly(authentication.get())))
                        // M2—M7 路径暂用「登录即可」，待各自 owner 核对 api_permissions
                        // 后再逐个切到 access(permissionManager)，避免漏配导致误拒
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder)
                                .jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        "UNAUTHORIZED", "未认证"))
                        .accessDeniedHandler((request, response, exception) ->
                                writeError(response, HttpServletResponse.SC_FORBIDDEN,
                                        "FORBIDDEN", "无权限")));

        // test profile 才有该 bean：JWT 之后再兜底 X-Account-* 头，兼容 M3 既有集成测试
        TestHeaderAuthFilter headerFilter = testFilter.getIfAvailable();
        if (headerFilter != null) {
            http.addFilterAfter(
                    headerFilter,
                    org.springframework.security.oauth2.server.resource.web.authentication
                            .BearerTokenAuthenticationFilter.class);
        }
        return http.build();
    }

    /** 与 {@code JwtTokenIssuer} 共用同一环境变量密钥（02 §2.1）。 */
    @Bean
    public JwtDecoder jwtDecoder(@Value("${m1.jwt.secret:}") String secret) {
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        SecretKeySpec key = new SecretKeySpec(keyBytes, "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    /**
     * 是否“仅系统管理员”身份（无学生 / 教师 / 学校管理员角色）。
     *
     * <p>系统管理员只允许访问系统管理接口（/api/v1/system/**）与本人认证接口；
     * 其余 /api/v1/**（M2—M7 学校业务）在本类统一拒绝，避免出现无 school_id 的
     * 业务请求或误用学校管理能力。若账号同时拥有其他角色，则按多角色并集处理。
     */
    private static boolean isSystemAdminOnly(
            org.springframework.security.core.Authentication authentication) {
        if (authentication == null) {
            return false;
        }
        java.util.Set<String> roles = new java.util.HashSet<>();
        Object principal = authentication.getPrincipal();
        if (principal instanceof org.springframework.security.oauth2.jwt.Jwt jwt) {
            java.util.List<String> claim = jwt.getClaimAsStringList("roles");
            if (claim == null || claim.isEmpty()) {
                String type = jwt.getClaimAsString("account_type");
                if (type != null && !type.isBlank()) {
                    claim = java.util.List.of(type);
                }
            }
            if (claim != null) {
                for (String role : claim) {
                    if (role != null && !role.isBlank()) {
                        roles.add(role.toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
        }
        if (roles.isEmpty()) {
            for (org.springframework.security.core.GrantedAuthority authority
                    : authentication.getAuthorities()) {
                String value = authority.getAuthority();
                if (value != null && value.startsWith("ROLE_")) {
                    roles.add(value.substring("ROLE_".length()).toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        return roles.contains("system_admin") && roles.stream()
                .allMatch(role -> role.equals("system_admin"));
    }

    /**
     * 角色 claim 映射为 {@code ROLE_*}。
     *
     * <p>多角色（V14）：JWT 的 {@code roles} 数组全部映射，如教师兼管理员
     * → {@code ROLE_TEACHER} + {@code ROLE_ADMIN}；旧 token 无 {@code roles}
     * 时退回 {@code account_type} 单值。权限列表不写进 token（03 §3.3）。
     */
    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            java.util.List<String> roles = jwt.getClaimAsStringList("roles");
            if (roles == null || roles.isEmpty()) {
                String type = jwt.getClaimAsString("account_type");
                roles = type == null || type.isBlank() ? java.util.List.of() : java.util.List.of(type);
            }
            return roles.stream()
                    .filter(value -> value != null && !value.isBlank())
                    .map(value -> (org.springframework.security.core.GrantedAuthority)
                            new SimpleGrantedAuthority(
                                    "ROLE_" + value.toUpperCase(java.util.Locale.ROOT)))
                    .toList();
        });
        return converter;
    }

    private static void writeError(
            HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String traceId = TraceId.current();
        String traceJson = traceId == null || traceId.isBlank()
                ? "null" : "\"" + traceId + "\"";
        response.getWriter().write(
                "{\"code\":\"" + code + "\",\"message\":\"" + message
                        + "\",\"details\":{},\"trace_id\":" + traceJson + "}");
    }
}
