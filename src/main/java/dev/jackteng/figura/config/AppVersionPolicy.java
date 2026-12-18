package dev.jackteng.figura.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Item I: minimum supported App version. The App sends its build number as {@code X-App-Version-Code} on every
 * request. Below {@code shop.app.min-version-code} the API answers 426 {@code APP_UPDATE_REQUIRED} for every
 * {@code /api/mobile/*} request (except {@code /api/mobile/app-config}), and the App shows a blocking update screen.
 * <ul>
 * <li>{@code shop.app.min-version-code} (default 0 = off).</li>
 * <li>{@code shop.app.update-url}: optional HTTPS download page shown in the App.</li>
 * <li>{@code shop.app.require-version-header} (default false): when true, a mobile request WITHOUT the header (builds
 *     before this mechanism) is also refused. Older builds cannot show the update screen; they show a generic error.</li>
 * </ul>
 */
@Configuration
public class AppVersionPolicy {
    public static final String HEADER = "X-App-Version-Code", ERROR_CODE = "APP_UPDATE_REQUIRED";
    private final int minVersion; private final String updateUrl; private final boolean requireHeader;

    public AppVersionPolicy(@Value("${shop.app.min-version-code:0}") int minVersion,
                            @Value("${shop.app.update-url:}") String updateUrl,
                            @Value("${shop.app.require-version-header:false}") boolean requireHeader) {
        if (minVersion < 0) throw new IllegalArgumentException("shop.app.min-version-code must be >= 0");
        String url = updateUrl == null ? "" : updateUrl.trim();
        if (!url.isEmpty()) {
            URI uri = URI.create(url);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                throw new IllegalArgumentException("shop.app.update-url must be an https URL");
        }
        this.minVersion = minVersion; this.updateUrl = url.isEmpty() ? null : url; this.requireHeader = requireHeader;
    }

    /** Public view for {@code GET /api/mobile/app-config}. */
    public Map<String, Object> config() {
        var out = new LinkedHashMap<String, Object>();
        out.put("minVersionCode", minVersion); out.put("updateUrl", updateUrl);
        return out;
    }

    /**
     * Requests the App's own HTTP client does not make (no header possible): CORS preflight and 3D model files fetched
     * by the embedded viewer. They are read-only public resources, so they are never refused.
     */
    static final java.util.regex.Pattern MEDIA = java.util.regex.Pattern.compile("^/api/mobile/catalog/products/[^/]+/model/[^/]+$");
    boolean outdated(String method, String path, String header) {
        if ("OPTIONS".equals(method)) return false;
        if (("GET".equals(method) || "HEAD".equals(method)) && path != null && MEDIA.matcher(path).matches()) return false;
        return outdated(path, header);
    }
    /** True when this request must be refused. */
    boolean outdated(String path, String header) {
        if (minVersion <= 0 || path == null || !path.startsWith("/api/mobile/") || path.equals("/api/mobile/app-config")) return false;
        if (header == null || header.isBlank()) return requireHeader;
        try { return Integer.parseInt(header.trim()) < minVersion; }
        catch (NumberFormatException e) { return true; }   // a malformed build number is not trusted
    }

    @Bean public FilterRegistrationBean<OncePerRequestFilter> appVersionFilter() {
        var filter = new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
                if (!outdated(request.getMethod(), request.getServletPath(), request.getHeader(HEADER))) { chain.doFilter(request, response); return; }
                response.setStatus(426);
                response.setHeader("Cache-Control", "no-store");
                response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
                String url = updateUrl == null ? "null" : "\"" + updateUrl.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
                response.getWriter().write("{\"code\":1,\"errorCode\":\"" + ERROR_CODE + "\",\"message\":\"請更新 App 後再使用\",\"data\":{\"minVersionCode\":" + minVersion + ",\"updateUrl\":" + url + "}}");
            }
        };
        var r = new FilterRegistrationBean<OncePerRequestFilter>(filter);
        r.setOrder(Ordered.HIGHEST_PRECEDENCE + 20); r.addUrlPatterns("/*"); r.setName("appVersionFilter");
        return r;
    }
}
