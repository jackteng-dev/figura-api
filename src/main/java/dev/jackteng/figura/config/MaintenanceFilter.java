package dev.jackteng.figura.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Item B: while {@link MaintenanceMode} is read-only, every request that can write to the database gets
 * 503 + {@code Retry-After} + {@code MAINTENANCE_READ_ONLY} before Spring Security (so login, refresh, payment callbacks
 * and all staff/customer writes are stopped). GET/HEAD/OPTIONS pass, except the few GETs that write
 * ({@link #WRITING_GETS}). Write requests that are allowed are counted while in flight for {@code /maintenance/status}.
 * Registered on the application port only; the management port (actuator) is a separate context.
 */
public class MaintenanceFilter extends OncePerRequestFilter {
    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    /**
     * GET endpoints that write: OIDC callback (login, session, login record), CSV exports/reports (export_audit) and the
     * referral code, which is created on first read.
     */
    static final Pattern WRITING_GETS = Pattern.compile(
            "^/api/customer/auth/oidc/[^/]+/callback$|^/api/admin/exports/[^/]+\\.csv$|^/api/admin/reports/[^/]+\\.csv$"
            + "|^/api/(?:mobile/)?customer/referral$");
    private final MaintenanceMode mode;
    public MaintenanceFilter(MaintenanceMode mode) { this.mode = mode; }

    static boolean writes(String method, String path) {
        return !SAFE.contains(method) || path != null && WRITING_GETS.matcher(path).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (!writes(request.getMethod(), request.getServletPath())) { chain.doFilter(request, response); return; }
        // Check and count in one step under the switch's lock, so "idle" can never miss a request admitted just before on().
        if (!mode.admitWrite()) { reject(response); return; }
        try { chain.doFilter(request, response); } finally { mode.exitWrite(); }
    }

    private void reject(HttpServletResponse response) throws IOException {
        Long remaining = mode.remainingSeconds();
        long retry = remaining == null ? 300 : Math.max(30, Math.min(3600, remaining));
        response.setStatus(503);
        response.setHeader("Retry-After", Long.toString(retry));
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":1,\"errorCode\":\"" + MaintenanceMode.ERROR_CODE + "\",\"message\":\"系統維護中，暫停資料異動，請稍後再試\",\"data\":{\"retryAfterSeconds\":" + retry + "}}");
    }

}
