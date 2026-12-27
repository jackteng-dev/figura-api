package dev.jackteng.figura.utils;

import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.pojo.CustomerPrincipal;
import dev.jackteng.figura.service.CustomerSessionService;
import java.util.List;
import dev.jackteng.figura.pojo.User;
import dev.jackteng.figura.service.AdminSessionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.util.Set;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private static final Set<String> PUBLIC = Set.of("/api/admin/login", "/api/admin/login/mfa", "/api/admin/login/mfa/setup", "/api/admin/login/mfa/enroll", "/api/admin/logout", "/api/auth/refresh", "/api/auth/csrf",
            // 公開沙盒：正式環境這兩個路徑沒有功能（回 404），沙盒模式才提供設定與臨時帳號建立
            "/api/sandbox/config", "/api/sandbox/mfa-demo/accounts",
            "/api/customer/auth/register", "/api/customer/auth/login", "/api/customer/auth/login/mfa", "/api/customer/auth/refresh", "/api/customer/auth/logout",
            "/api/customer/auth/email/verify", "/api/customer/auth/password/forgot", "/api/customer/auth/password/reset");
    private final AdminSessionService sessions;
    private final CustomerSessionService customers;
    private final AntPathMatcher matcher = new AntPathMatcher();
    public JwtAuthenticationFilter(AdminSessionService sessions, CustomerSessionService customers) { this.sessions = sessions; this.customers = customers; }
    private org.springframework.core.env.Environment env;
    @org.springframework.beans.factory.annotation.Autowired(required=false) void environment(org.springframework.core.env.Environment env){this.env=env;}
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        String path = request.getServletPath();
        // P12: health/prometheus on the loopback management port only (never through the public port).
        if (env != null && dev.jackteng.figura.config.ManagementDefaults.isManagementRequest(request, env)) { chain.doFilter(request, response); return; }
        if (modelPublicRoute(path,request.getMethod()) || mobileCatalogRoute(path,request.getMethod())) { chain.doFilter(request,response); return; }
        if (aiPublicRoute(path,request.getMethod())) {
            // Public POSTs retain the normal CSRF chain, including /mobile public variants.
            // Optional credentials are used only for the additional per-customer support limit.
            if(path.endsWith("/support/ai/ask")) {
                try {
                    dev.jackteng.figura.pojo.Customer c=null;
                    if(path.startsWith("/api/mobile/")) {String h=request.getHeader("Authorization");if(h!=null&&h.startsWith("Bearer ")&&h.length()<=4096)c=customers.mobileAuthenticate(h.substring(7));}
                    else {String token=JwtUtil.extractCookieToken(request,CustomerSessionService.ACCESS_COOKIE);if(token!=null)c=customers.authenticate(token);}
                    if(c!=null)SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new CustomerPrincipal(c.getId()),null,List.of()));
                }catch(RuntimeException ignored){ /* Guest questions remain public. */ }
            }
            try {chain.doFilter(request,response);} finally {SecurityContextHolder.clearContext();}return;
        }
        if ("GET".equals(request.getMethod()) && (path.equals("/api/catalog/exchange-rates") || path.equals("/api/catalog/calendar") || path.equals("/api/catalog/calendar.ics") || path.equals("/api/catalog/home-sections") || matcher.match("/api/catalog/products/*/recommendations",path) || matcher.match("/api/catalog/products/*/reviews",path) || matcher.match("/api/catalog/reviews/*/images/*",path) || path.equals("/api/catalog/preorders") || matcher.match("/api/catalog/preorders/*",path) || path.equals("/api/catalog/products") || path.equals("/api/catalog/facets") || path.equals("/api/catalog/promotions") || matcher.match("/api/catalog/products/*",path) || matcher.match("/api/catalog/products/*/image/*",path) || matcher.match("/api/catalog/products/*/image",path) || path.startsWith("/api/seo/") || path.equals("/api/site-pages") || matcher.match("/api/site-pages/*",path))) {
            chain.doFilter(request,response); return;
        }
        if ("POST".equals(request.getMethod()) && (path.equals("/api/payments/mock/callback") || path.equals("/api/preorder-payments/mock/callback") || path.equals("/api/payments/ecpay/callback"))) { chain.doFilter(request,response); return; }
        if (oidcPublicRoute(path,request.getMethod())) {
            String token=JwtUtil.extractCookieToken(request,CustomerSessionService.ACCESS_COOKIE);
            if(token!=null && !path.endsWith("/providers")) {
                try {var c=customers.authenticate(token);SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new CustomerPrincipal(c.getId()),null,List.of()));}
                catch(RuntimeException ignored){ /* LOGIN is public; LINK still requires an active bound session. */ }
            }
            try {chain.doFilter(request,response);} finally {SecurityContextHolder.clearContext();}return;
        }
        if (PUBLIC.contains(path)) { chain.doFilter(request, response); return; }
        if (path.equals("/api/user") || path.startsWith("/api/user/")) { error(response, 410, "舊會員 API 已停用"); return; }
        if (path.equals("/api/customer") || path.startsWith("/api/customer/")) {
            dev.jackteng.figura.pojo.Customer customer;
            try { customer = customers.authenticate(JwtUtil.extractCookieToken(request, CustomerSessionService.ACCESS_COOKIE)); }
            catch (ResponseStatusException e) { error(response, 401, "顧客登入狀態無效"); return; }
            catch (RuntimeException e) { error(response, 503, "登入服務暫時無法使用"); return; }
            if (customer == null) { error(response, 401, "顧客登入狀態無效"); return; }
            String method=request.getMethod();
            boolean allowed=customerRouteAllowed(path,method);
            if (!allowed) {
                error(response, 403, "無使用權限"); return;
            }
            var authentication = new UsernamePasswordAuthenticationToken(new CustomerPrincipal(customer.getId()), null, List.of());
            SecurityContextHolder.getContext().setAuthentication(authentication);
            try { chain.doFilter(request,response); } finally { SecurityContextHolder.clearContext(); }
            return;
        }
        User user;
        try { user = sessions.authenticate(JwtUtil.extractCookieToken(request, "accessToken")); }
        catch (ResponseStatusException e) { error(response, 401, "登入狀態無效"); return; }
        catch (RuntimeException e) { error(response, 503, "登入服務暫時無法使用"); return; }
        if (user == null) { error(response, 401, "登入狀態無效"); return; }
        if ((path.startsWith("/api/role/") && !"GET".equals(request.getMethod()))
                || Set.of("/api/admin/register","/api/admin/stopAccount","/api/admin/user/update").contains(path)) {
            error(response,410,"舊存取管理寫入已停用，請使用新版管理 API"); return;
        }
        // 備援碼保存確認未完成（系統管理員／店長）：只允許查看自身狀態、重新產生與確認，其餘業務 API 一律拒絕
        if (Boolean.TRUE.equals(user.getMfaBackupAckPending()) && !(("/api/auth/me".equals(path) && "GET".equals(request.getMethod()))
                || ("/api/admin/mfa".equals(path) && "GET".equals(request.getMethod()))
                || (("/api/admin/mfa/backup-codes".equals(path) || "/api/admin/mfa/backup-codes/ack".equals(path)) && "POST".equals(request.getMethod())))) {
            response.setStatus(403); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"code\":1,\"errorCode\":\"MFA_BACKUP_ACK_REQUIRED\",\"message\":\"請先下載並確認保存雙因素備援碼\",\"data\":null}");
            return;
        }
        // 公開沙盒帳號限制（帳號類型由後端依目前設定判斷，不信任任何請求內容）
        String method = request.getMethod();
        if ("SANDBOX_SHARED".equals(user.getAccountKind())) {
            // 共用展示帳號：不能管理 MFA／備援碼、員工與角色、上傳，也不能改任何人的帳密或安全設定
            boolean security = (path.startsWith("/api/admin/mfa") && !"GET".equals(method))
                    || (path.startsWith("/api/admin/access/") && !"GET".equals(method))
                    || path.equals("/api/upload") || path.startsWith("/api/upload/");
            if (security) { errorCode(response, 403, "SANDBOX_SHARED_ACCOUNT", "這是公開沙盒的共用展示帳號，已停用安全設定變更"); return; }
        } else if ("SANDBOX_MFA_DEMO".equals(user.getAccountKind())) {
            // MFA 展示臨時帳號：只能讀取，以及操作自己的 MFA（重新產生／確認備援碼）
            boolean selfMfa = "POST".equals(method) && (path.equals("/api/admin/mfa/backup-codes") || path.equals("/api/admin/mfa/backup-codes/ack"));
            if (!"GET".equals(method) && !selfMfa) { errorCode(response, 403, "SANDBOX_DEMO_ACCOUNT", "MFA 展示帳號只能瀏覽與操作自己的雙因素設定"); return; }
        }
        // 雙因素自助設定：任何已登入員工都可管理自己的 MFA，不需額外權限
        boolean self = path.equals("/api/admin/mfa") || matcher.match("/api/admin/mfa/*", path) || path.equals("/api/admin/mfa/backup-codes/ack");
        boolean authorized = self || ("/api/auth/me".equals(path) && "GET".equals(request.getMethod())) || user.getPermissions().stream().anyMatch(p ->
                p.getUrl() != null && p.getMethod() != null && matcher.match(p.getUrl(), path) && p.getMethod().equalsIgnoreCase(request.getMethod()));
        if (!authorized) { error(response, 403, "無使用權限"); return; }
        var authorities = user.getPermissions().stream().map(p -> new SimpleGrantedAuthority(p.getName())).distinct().toList();
        var principal = new CustomUserDetails(user.getUsername(), user.getId(), authorities);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, authorities));
        try { chain.doFilter(request, response); } finally { SecurityContextHolder.clearContext(); }
    }
    public static boolean modelPublicRoute(String path,String method) {
        // OPTIONS: credential-free CORS preflight for Range reads (AR viewers); never carries a session.
        return ("GET".equals(method)||"HEAD".equals(method)||"OPTIONS".equals(method)) && new AntPathMatcher().match(
            path.startsWith("/api/mobile/")?"/api/mobile/catalog/products/*/model/*":"/api/catalog/products/*/model/*",path);
    }
    public static boolean mobileCatalogRoute(String path,String method) {
        return "GET".equals(method) && (Set.of("/api/mobile/app-config","/api/mobile/catalog/products","/api/mobile/catalog/exchange-rates","/api/mobile/catalog/facets","/api/mobile/catalog/calendar","/api/mobile/catalog/calendar.ics","/api/mobile/catalog/home-sections").contains(path)
            || new AntPathMatcher().match("/api/mobile/catalog/products/*",path)
            || new AntPathMatcher().match("/api/mobile/catalog/products/*/recommendations",path));
    }
    public static boolean aiPublicRoute(String path,String method) {
        return (method.equals("GET")&&Set.of("/api/catalog/semantic-search","/api/mobile/catalog/semantic-search").contains(path))
            || (method.equals("POST")&&Set.of("/api/catalog/image-search","/api/mobile/catalog/image-search","/api/support/ai/ask","/api/mobile/support/ai/ask").contains(path));
    }
    public static boolean oidcPublicRoute(String path,String method) {
        var matcher=new AntPathMatcher();
        String base=path.startsWith("/api/mobile/")?"/api/mobile/customer/auth/oidc/":"/api/customer/auth/oidc/";
        return (method.equals("GET")&&path.equals(base+"providers"))
            || (method.equals("POST")&&matcher.match(base+"*/start",path))
            || (method.equals(base.contains("/mobile/")?"POST":"GET")&&matcher.match(base+"*/callback",path));
    }
    public static boolean customerRouteAllowed(String path,String method) {
        var matcher=new AntPathMatcher();
        return (path.equals("/api/customer/security/mfa")&&method.equals("GET"))
                    || (Set.of("/api/customer/security/mfa/setup","/api/customer/security/mfa/enable","/api/customer/security/mfa/disable","/api/customer/security/mfa/backup-codes","/api/customer/security/sessions/revoke-others").contains(path)&&method.equals("POST"))
                    || (Set.of("/api/customer/security/sessions","/api/customer/security/events").contains(path)&&method.equals("GET"))
                    || (matcher.match("/api/customer/security/sessions/*/*",path)&&method.equals("DELETE"))
                    || (path.equals("/api/customer/privacy/consents")&&(method.equals("GET")||method.equals("PUT")))
                    || (Set.of("/api/customer/privacy/exports","/api/customer/privacy/deletion-requests").contains(path)&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/privacy/exports/*/download",path)&&method.equals("GET"))
                    || (matcher.match("/api/customer/privacy/deletion-requests/*/cancel",path)&&method.equals("POST"))
                    || (path.equals("/api/customer/auth/reauth")&&method.equals("POST"))
                    || (path.equals("/api/customer/identities")&&method.equals("GET"))
                    || (matcher.match("/api/customer/identities/*",path)&&method.equals("DELETE"))
                    || (path.equals("/api/customer/notifications/unread-count")&&method.equals("GET"))
                    || (path.equals("/api/customer/notifications/read-all")&&method.equals("POST"))
                    || (path.equals("/api/customer/push-devices")&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/push-devices/*",path)&&method.equals("DELETE"))
                    || (path.equals("/api/customer/push/config")&&method.equals("GET"))
                    || (path.equals("/api/customer/me")&&method.equals("GET"))
                    || (path.equals("/api/customer/calendar.ics")&&method.equals("GET"))
                    || (matcher.match("/api/customer/catalog/products/*",path)&&method.equals("GET"))
                    || (path.equals("/api/customer/browsing")&&(method.equals("GET")||method.equals("DELETE")))
                    || (matcher.match("/api/customer/browsing/*",path)&&method.equals("POST"))
                    || (path.equals("/api/customer/personalization")&&(method.equals("GET")||method.equals("PUT")))
                    || (path.equals("/api/customer/reviews")&&method.equals("GET"))
                    || (matcher.match("/api/customer/reviews/products/*",path)&&method.equals("PUT"))
                    || (matcher.match("/api/customer/reviews/*",path)&&method.equals("DELETE"))
                    || (matcher.match("/api/customer/reviews/*/images",path)&&method.equals("POST"))
                    || (matcher.match("/api/customer/reviews/*/images/*",path)&&(method.equals("DELETE")||method.equals("GET")))
                    || (matcher.match("/api/customer/reviews/*/vote",path)&&method.equals("PUT"))
                    || (matcher.match("/api/customer/reviews/*/reports",path)&&method.equals("POST"))
                    || (path.equals("/api/customer/email/verification")&&method.equals("POST"))
                    || (path.equals("/api/customer/cart")&&method.equals("GET"))
                    || (matcher.match("/api/customer/cart/items/*",path)&&(method.equals("PUT")||method.equals("DELETE")))
                    || (matcher.match("/api/customer/cart/preorders/*",path)&&(method.equals("PUT")||method.equals("DELETE")))
                    || (path.equals("/api/customer/orders")&&(method.equals("GET")||method.equals("POST")))
                    || (path.equals("/api/customer/orders/direct")&&method.equals("POST"))
                    || (path.equals("/api/customer/order-center")&&method.equals("GET"))
                    || (path.equals("/api/customer/checkout/quote")&&method.equals("GET"))
                    || (path.equals("/api/customer/checkout/pickup-stores")&&method.equals("GET"))
                    || (matcher.match("/api/customer/checkout/requests/*",path)&&method.equals("GET"))
                    || (path.equals("/api/customer/checkout")&&method.equals("POST"))
                    || (path.equals("/api/customer/preorders")&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/preorders/*",path)&&method.equals("GET"))
                    || (matcher.match("/api/customer/preorders/*/cancel",path)&&method.equals("POST"))
                    || (matcher.match("/api/customer/preorders/*/mock-payments",path)&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/preorder-payments/*/simulate",path)&&method.equals("POST"))
                    || (matcher.match("/api/customer/orders/*",path)&&method.equals("GET"))
                    || (matcher.match("/api/customer/orders/*/mock-return",path)&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/orders/*/cancel",path)&&method.equals("POST"))
                    || (matcher.match("/api/customer/orders/*/mock-payments",path)&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/mock-payments/*/simulate",path)&&method.equals("POST"))
                    || (matcher.match("/api/customer/orders/*/ecpay-payments",path)&&method.equals("POST"))
                    || (path.equals("/api/customer/addresses")&&method.equals("GET"))
                    || (matcher.match("/api/customer/addresses/*",path)&&(method.equals("PUT")||method.equals("DELETE")))
                    // Commerce V2 Phase 3：收藏、商品提醒、通知偏好、站內通知
                    || (path.equals("/api/customer/favorites")&&method.equals("GET"))
                    || (path.equals("/api/customer/favorites/ids")&&method.equals("GET"))
                    || (path.equals("/api/customer/favorites/merge")&&method.equals("POST"))
                    || (matcher.match("/api/customer/favorites/*",path)&&!path.endsWith("/merge")&&!path.endsWith("/ids")&&(method.equals("PUT")||method.equals("DELETE")))
                    || (path.equals("/api/customer/product-alerts")&&method.equals("GET"))
                    || (matcher.match("/api/customer/product-alerts/*",path)&&method.equals("PUT"))
                    || (path.equals("/api/customer/notification-preferences")&&(method.equals("GET")||method.equals("PUT")))
                    || (path.equals("/api/customer/notifications")&&method.equals("GET"))
                    || (path.equals("/api/customer/notifications/read")&&method.equals("POST"))
                    // Commerce V2 Phase 5：出貨單合併與私人倉庫
                    || (path.equals("/api/customer/shipments")&&method.equals("GET"))
                    || (path.equals("/api/customer/shipments/merge")&&method.equals("POST"))
                    || ((matcher.match("/api/customer/shipments/*/hold",path)||matcher.match("/api/customer/shipments/*/release",path))&&method.equals("POST"))
                    // Commerce V2 Phase 6：客服單與物流追蹤
                    || (matcher.match("/api/customer/shipments/*/tracking",path)&&method.equals("GET"))
                    || (path.equals("/api/customer/support-tickets")&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/support-tickets/*",path)&&method.equals("GET"))
                    || (matcher.match("/api/customer/support-tickets/*/messages",path)&&method.equals("POST"))
                    // Commerce V3 Phase 1：促銷活動、領券、我的優惠券、訂單折扣明細
                    || (path.equals("/api/customer/promotions")&&method.equals("GET"))
                    || (matcher.match("/api/customer/promotions/*/claim",path)&&method.equals("POST"))
                    || (path.equals("/api/customer/coupons")&&method.equals("GET"))
                    || (matcher.match("/api/customer/order-discounts/*/*",path)&&method.equals("GET"))
                    // Commerce V3 Phase 2：會員等級、點數、購物金、生日、推薦
                    || (path.equals("/api/customer/loyalty")&&method.equals("GET"))
                    || (path.equals("/api/customer/loyalty/entries")&&method.equals("GET"))
                    || (path.equals("/api/customer/birthday")&&method.equals("PUT"))
                    || (path.equals("/api/customer/referral")&&(method.equals("GET")||method.equals("POST")))
                    || (matcher.match("/api/customer/order-tenders/*/*",path)&&method.equals("GET"))
                    || (path.equals("/api/customer/invoice-profile")&&(method.equals("GET")||method.equals("PUT")))
                    || (path.equals("/api/customer/invoices")&&method.equals("GET"));
    }
    private void errorCode(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":1,\"errorCode\":\"" + code + "\",\"message\":\"" + message + "\",\"data\":null}");
    }
    private void error(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":1,\"message\":\"" + message + "\",\"data\":null}");
    }
}
