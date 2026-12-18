package dev.jackteng.figura.utils;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

@Configuration
public class SecurityConfig {
    @Bean @org.springframework.core.annotation.Order(1)
    public SecurityFilterChain mobileChain(HttpSecurity http,dev.jackteng.figura.service.CustomerSessionService customers) throws Exception {
        // Cookie credentials are never read by this chain. Only this namespace is exempt from CSRF.
        http.securityMatcher("/api/mobile/customer","/api/mobile/customer/**")
                .csrf(AbstractHttpConfigurer::disable).formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable).sessionManagement(AbstractHttpConfigurer::disable)
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .addFilterBefore(new MobileAuthenticationFilter(customers),UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.requestMatchers(org.springframework.http.HttpMethod.POST,
                        "/api/mobile/customer/auth/register","/api/mobile/customer/auth/login", "/api/mobile/customer/auth/login/mfa",
                        "/api/mobile/customer/auth/refresh","/api/mobile/customer/auth/logout").permitAll()
                        .requestMatchers(request -> JwtAuthenticationFilter.oidcPublicRoute(request.getServletPath(),request.getMethod())).permitAll()
                        .anyRequest().authenticated());
        return http.build();
    }
    @Bean public BCryptPasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }
    @Bean public FilterRegistrationBean<JwtAuthenticationFilter> disableServletRegistration(JwtAuthenticationFilter filter) {
        var registration = new FilterRegistrationBean<>(filter); registration.setEnabled(false); return registration;
    }
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtAuthenticationFilter filter, @Value("${auth.cookie-secure:true}") boolean secure, org.springframework.core.env.Environment env) throws Exception {
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieCustomizer(cookie -> cookie.httpOnly(true).secure(secure).sameSite("Strict").path("/"));
        http.formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                // Cookie JWT 每次驗證；不使用 HttpSession，也不把每次請求當成新的 session 登入。
                .sessionManagement(AbstractHttpConfigurer::disable)
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .csrf(config -> config.csrfTokenRepository(csrf).csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()).ignoringRequestMatchers(request -> dev.jackteng.figura.config.ManagementDefaults.isManagementRequest(request, env), request -> "POST".equals(request.getMethod()) && ("/api/payments/mock/callback".equals(request.getServletPath()) || "/api/preorder-payments/mock/callback".equals(request.getServletPath()) || "/api/payments/ecpay/callback".equals(request.getServletPath()))))
                .addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(config -> config.accessDeniedHandler((request, response, error) -> {
                    response.setStatus(403); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
                    response.getWriter().write("{\"code\":1,\"errorCode\":\"CSRF_INVALID\",\"message\":\"操作驗證失效\"}");
                }))
                .authorizeHttpRequests(auth -> auth.requestMatchers(request -> dev.jackteng.figura.config.ManagementDefaults.isManagementRequest(request, env)).permitAll().requestMatchers(org.springframework.http.HttpMethod.GET,"/api/catalog/exchange-rates","/api/catalog/calendar","/api/catalog/calendar.ics","/api/catalog/home-sections","/api/catalog/products/*/recommendations","/api/catalog/products/*/reviews","/api/catalog/reviews/*/images/*","/api/catalog/preorders","/api/catalog/preorders/*","/api/catalog/products","/api/catalog/facets","/api/catalog/promotions","/api/catalog/products/*","/api/catalog/products/*/image/*","/api/catalog/products/*/image","/api/seo/head","/api/seo/body","/api/seo/meta","/api/seo/sitemap.xml","/api/seo/sitemap-*.xml","/api/seo/robots.txt","/api/seo/guides","/api/seo/guides/*","/api/site-pages","/api/site-pages/*").permitAll()
                        .requestMatchers("/api/admin/login", "/api/admin/login/mfa", "/api/admin/login/mfa/setup", "/api/admin/login/mfa/enroll", "/api/admin/logout", "/api/auth/refresh", "/api/auth/csrf",
                        "/api/sandbox/config", "/api/mobile/app-config", "/api/sandbox/mfa-demo/accounts",
                        "/api/customer/auth/register", "/api/customer/auth/login", "/api/customer/auth/login/mfa", "/api/customer/auth/refresh", "/api/customer/auth/logout",
                        "/api/customer/auth/email/verify", "/api/customer/auth/password/forgot", "/api/customer/auth/password/reset").permitAll()
                        .requestMatchers(request -> JwtAuthenticationFilter.modelPublicRoute(request.getServletPath(),request.getMethod())).permitAll()
                        .requestMatchers(request -> JwtAuthenticationFilter.mobileCatalogRoute(request.getServletPath(),request.getMethod())).permitAll()
                        .requestMatchers(request -> JwtAuthenticationFilter.aiPublicRoute(request.getServletPath(),request.getMethod())).permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.POST,"/api/payments/mock/callback","/api/preorder-payments/mock/callback","/api/payments/ecpay/callback").permitAll()
                        .requestMatchers(request -> JwtAuthenticationFilter.oidcPublicRoute(request.getServletPath(),request.getMethod())).permitAll()
                        .anyRequest().authenticated());
        return http.build();
    }
}
