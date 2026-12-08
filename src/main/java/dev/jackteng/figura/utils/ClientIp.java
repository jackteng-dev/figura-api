package dev.jackteng.figura.utils;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.InetAddress;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The client IP used for rate limits, login records and OIDC binding.
 * <p>Default ({@code shop.security.client-ip.header} empty): the TCP peer address. Behind a reverse proxy
 * that is the proxy, so per-IP limits would group every visitor together; set the header the proxy
 * writes (for example {@code X-Real-IP}, or {@code CF-Connecting-IP} when Cloudflare is the only way in).
 * <p>The header is believed only when the TCP peer is one of {@code shop.security.client-ip.trusted-proxies}
 * (default loopback) and it holds exactly one IP literal. {@code X-Forwarded-For} chains are never parsed:
 * a client can prepend anything to them.
 */
@Component
public class ClientIp {
    private static final Logger log=LoggerFactory.getLogger(ClientIp.class);
    private static final Pattern IPV4=Pattern.compile("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
    private static final Pattern IPV6=Pattern.compile("^[0-9A-Fa-f:.]{2,45}$");
    private static volatile ClientIp instance;
    private final String header;private final Set<String> trusted;
    public ClientIp(Environment env){
        String h=env.getProperty("shop.security.client-ip.header","").trim();
        if(!h.isEmpty()&&(h.equalsIgnoreCase("X-Forwarded-For")||!h.matches("[A-Za-z0-9-]{1,64}")))throw new IllegalStateException("shop.security.client-ip.header must be a single-value header such as X-Real-IP, not X-Forwarded-For");
        header=h;
        var set=new HashSet<String>();
        for(var p:env.getProperty("shop.security.client-ip.trusted-proxies","127.0.0.1,::1").split(","))if(!p.isBlank())set.add(normalize(p.trim()));
        trusted=Set.copyOf(set);
        if(header.isEmpty()&&env.getProperty("shop.security.login-ip-limit.enabled",Boolean.class,false))
            log.warn("login-ip-limit is enabled without shop.security.client-ip.header: behind a reverse proxy every visitor shares the proxy address");
        instance=this;
    }
    /** For code paths without injection (static helpers); falls back to the TCP peer before the bean exists. */
    public static String of(HttpServletRequest request){var i=instance;return i==null?(request==null?null:request.getRemoteAddr()):i.resolve(request);}
    public String resolve(HttpServletRequest request){
        if(request==null)return null;
        String peer=request.getRemoteAddr();
        if(header.isEmpty()||peer==null||!trusted.contains(normalize(peer)))return peer;
        var values=Collections.list(Optional.ofNullable(request.getHeaders(header)).orElse(Collections.emptyEnumeration()));
        if(values.size()!=1)return peer;
        String v=values.get(0).trim();
        if(!(IPV4.matcher(v).matches()||(v.contains(":")&&IPV6.matcher(v).matches()&&parses(v))))return peer;
        return normalize(v);
    }
    private static boolean parses(String v){try{InetAddress.getByName(v);return true;}catch(Exception e){return false;}}
    static String normalize(String ip){
        // Only literals reach here (validated or configured); getByName on a literal does no DNS lookup.
        try{if(ip.contains(":")&&IPV6.matcher(ip).matches())return InetAddress.getByName(ip).getHostAddress();}catch(Exception ignored){ }
        return ip;
    }
}
