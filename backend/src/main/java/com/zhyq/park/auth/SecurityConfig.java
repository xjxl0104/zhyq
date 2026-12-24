package com.zhyq.park.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import java.util.stream.Collectors;
import com.zhyq.park.common.accesslog.AccessLogFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Spring Security 配置:无状态 JWT 鉴权。
 * - 放行登录、文档与控制器校验下载凭证的入口；其余一律需登录认证
 * - 401/403 统一 Result;方法级 @PreAuthorize 支持 RBAC
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final AccessLogFilter accessLogFilter;
    private final RestAuthEntryPoint authEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;

    @Value("${zhyq.cors.allowed-origins:http://localhost:*,http://127.0.0.1:*}")
    private String allowedOrigins;

    @Value("${springdoc.api-docs.enabled:true}")
    private boolean apiDocsEnabled;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter,
                          AccessLogFilter accessLogFilter,
                          RestAuthEntryPoint authEntryPoint,
                          RestAccessDeniedHandler accessDeniedHandler) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.accessLogFilter = accessLogFilter;
        this.authEntryPoint = authEntryPoint;
        this.accessDeniedHandler = accessDeniedHandler;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(c -> c.configurationSource(corsConfigurationSource()))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/mp/v1/auth/password-setup", "/mp/v1/auth/password-status").hasRole("MP")
                .requestMatchers("/wh/v1/auth/password-setup", "/wh/v1/auth/password-status").hasRole("WH")
                // Only the opaque partner-bound customer intake route is anonymous.
                .requestMatchers(HttpMethod.GET, "/mp/v1/public/referral/{token}").permitAll()
                .requestMatchers(HttpMethod.POST, "/mp/v1/public/referral/{token}").permitAll()
                .requestMatchers(HttpMethod.GET, "/open/quote-intake/{token}").permitAll()
                .requestMatchers(HttpMethod.POST, "/open/quote-intake/{token}").permitAll()
                .requestMatchers(HttpMethod.POST, "/open/public-calc/estimate", "/open/public-calc/lead").permitAll()
                .requestMatchers(HttpMethod.POST, "/open/v1/ad-leads/*").permitAll()
                // 集团「知人」HR 系统入转调离同步回调：控制器内强校验 HMAC-SHA256 签名或管理员身份。
                .requestMatchers(HttpMethod.POST, "/mkt/open/zhiren/staff-sync", "/open/mkt/zhiren/staff-sync").permitAll()
                .requestMatchers(HttpMethod.GET, "/open/shop-verify/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/open/shop-verify/*/submit").permitAll()
                .requestMatchers(HttpMethod.GET, "/open/invoice-upload/{token}").permitAll()
                .requestMatchers(HttpMethod.POST, "/open/invoice-upload/{token}").permitAll()
                .requestMatchers(
                        "/auth/login",
                        "/tenant-portal/auth/login",
                        "/mp/v1/auth/**",
                        "/wh/v1/auth/**",
                        "/pk/v1/auth/**",
                        "/open/v1/erp/**",
                        // 手机自助报修:业主扫码即填,不要求账号。控制器内做手机号校验与限流,
                        // 且只暴露"建单 + 按手机号查自己那几单",不开放工单列表。
                        "/public/repair/**",
                        "/favicon.ico", "/error"
                ).permitAll()
                // 应用日报日汇总:控制器校验配置里的固定 Bearer 令牌,不走 JWT。
                .requestMatchers(HttpMethod.GET, "/ops/daily-usage", "/ops/perf-period", "/ops/perf-biz-metrics").permitAll()
                // 接口文档只在显式开启时匿名可读；关闭后静态文档页也不再对外。
                .requestMatchers("/doc.html", "/webjars/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                        .access((authentication, context) -> new AuthorizationDecision(apiDocsEnabled))
                // 仅浏览器下载交接入口免 Bearer；控制器仍须验证绑定文件的一次性凭证。
                .requestMatchers(HttpMethod.GET, "/file/browser-download/*").permitAll()
                // 凭证签发、原始文件读取与上传等接口仍须登录，/uploads 不静态放行。
                .anyRequest().access((authentication, context) -> {
                    var current = authentication.get();
                    if (current == null || !current.isAuthenticated()
                            || current instanceof AnonymousAuthenticationToken) {
                        return new AuthorizationDecision(false);
                    }
                    var grants = current.getAuthorities().stream()
                            .map(authority -> authority.getAuthority()).collect(Collectors.toSet());
                    String path = context.getRequest().getRequestURI()
                            .substring(context.getRequest().getContextPath().length());
                    return new AuthorizationDecision(BusinessRouteAccess.allowed(
                            path, context.getRequest().getMethod(), grants));
                })
            )
            .exceptionHandling(e -> e
                .authenticationEntryPoint(authEntryPoint)
                .accessDeniedHandler(accessDeniedHandler)
            )
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(accessLogFilter, JwtAuthFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration cfg) throws Exception {
        return cfg.getAuthenticationManager();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        cfg.setAllowedOriginPatterns(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setAllowCredentials(true);
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
