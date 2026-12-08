package dev.jackteng.figura.utils;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class ClientIpTest {
    private static MockHttpServletRequest req(String peer,String... realIp){var r=new MockHttpServletRequest();r.setRemoteAddr(peer);for(var v:realIp)r.addHeader("X-Real-IP",v);r.addHeader("X-Forwarded-For","6.6.6.6, 7.7.7.7");return r;}
    @Test void defaultUsesTcpPeerAndIgnoresForwardedHeaders(){
        var ip=new ClientIp(new MockEnvironment());
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","203.0.113.9")));
    }
    @Test void headerOnlyFromTrustedProxyAndOnlyOneValidLiteral(){
        var ip=new ClientIp(new MockEnvironment().withProperty("shop.security.client-ip.header","X-Real-IP"));
        assertEquals("203.0.113.9",ip.resolve(req("127.0.0.1","203.0.113.9")));
        assertEquals("198.51.100.4",ip.resolve(req("198.51.100.4","203.0.113.9")),"untrusted peer cannot choose its IP");
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","203.0.113.9","203.0.113.10")),"duplicate header is ignored");
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","203.0.113.9, 1.1.1.1")),"lists are not parsed");
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","evil.example")),"hostnames never resolved");
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","999.1.1.1")));
        assertEquals("2001:db8:0:0:0:0:0:1",ip.resolve(req("0:0:0:0:0:0:0:1","2001:db8::1")),"IPv6 loopback peer is trusted in any spelling");
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1")),"missing header keeps the peer");
    }
    @Test void forwardedForIsRefusedAsConfiguredHeader(){
        assertThrows(IllegalStateException.class,()->new ClientIp(new MockEnvironment().withProperty("shop.security.client-ip.header","X-Forwarded-For")));
        assertThrows(IllegalStateException.class,()->new ClientIp(new MockEnvironment().withProperty("shop.security.client-ip.header","Bad Header")));
    }
    @Test void customTrustedProxyList(){
        var ip=new ClientIp(new MockEnvironment().withProperty("shop.security.client-ip.header","X-Real-IP").withProperty("shop.security.client-ip.trusted-proxies","10.0.0.5"));
        assertEquals("203.0.113.9",ip.resolve(req("10.0.0.5","203.0.113.9")));
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","203.0.113.9")));
    }
}
