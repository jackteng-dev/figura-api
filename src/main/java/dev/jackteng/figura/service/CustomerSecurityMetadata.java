package dev.jackteng.figura.service;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.net.InetAddress;
import java.util.Locale;

/** Stores only coarse metadata; never persists the original User-Agent or IP. */
public final class CustomerSecurityMetadata {
    private CustomerSecurityMetadata() {}
    public static String summary(String ua) {
        String s=ua==null?"":ua.toLowerCase(Locale.ROOT);
        String os=s.contains("android")?"Android":s.contains("iphone")||s.contains("ipad")?"iOS":s.contains("windows")?"Windows":s.contains("macintosh")||s.contains("mac os")?"macOS":s.contains("linux")?"Linux":"Unknown";
        String browser=s.contains("figura")||s.contains("dart/")?"Figura App":s.contains("edg/")?"Edge":s.contains("opr/")?"Opera":s.contains("chrome/")||s.contains("crios/")?"Chrome":s.contains("firefox/")||s.contains("fxios/")?"Firefox":s.contains("safari/")?"Safari":"Unknown";
        return browser+"／"+os;
    }
    public static String maskIp(String ip) {
        if(ip==null)return "Unknown";
        // Literal addresses only: InetAddress must never perform a DNS lookup on untrusted text.
        if(ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) {
            String[] p=ip.split("\\.");for(String v:p)if(Integer.parseInt(v)>255)return "Unknown";
            return Integer.parseInt(p[0])+"."+Integer.parseInt(p[1])+"."+Integer.parseInt(p[2])+".0/24";
        }
        String literal=ip.split("%",2)[0];
        if(!literal.contains(":")||!literal.matches("[0-9a-fA-F:.]+"))return "Unknown";
        try {
            byte[] b=InetAddress.getByName(literal).getAddress();
            if(b.length==4)return maskIp(InetAddress.getByAddress(b).getHostAddress());
            return String.format("%x:%x:%x::/48",((b[0]&255)<<8)|(b[1]&255),((b[2]&255)<<8)|(b[3]&255),((b[4]&255)<<8)|(b[5]&255));
        } catch(Exception e){return "Unknown";}
    }
    public static jakarta.servlet.http.HttpServletRequest request(){return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a?a.getRequest():null;}
    public static String client(){var r=request();return summary(r==null?null:r.getHeader("User-Agent"));}
    public static String ip(){var r=request();return maskIp(r==null?null:dev.jackteng.figura.utils.ClientIp.of(r));}
    public static String realm(){var r=request();return r!=null&&r.getServletPath().startsWith("/api/mobile/")?"APP":"WEB";}
}
