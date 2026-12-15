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
    private static ClientIp cidr(String list){return new ClientIp(new MockEnvironment().withProperty("shop.security.client-ip.header","X-Real-IP").withProperty("shop.security.client-ip.trusted-proxies",list));}
    @Test void cidrRangesTrustPeersInsideOnly(){
        var ip=cidr("172.16.0.0/12");
        assertEquals("203.0.113.7",ip.resolve(req("172.31.9.3","203.0.113.7")),"gateway backend IP inside 172.16.0.0/12");
        assertEquals("203.0.113.7",ip.resolve(req("172.16.0.1","203.0.113.7")),"first address of the range");
        assertEquals("203.0.113.7",ip.resolve(req("172.31.255.254","203.0.113.7")),"last address of the range");
        assertEquals("172.32.0.1",ip.resolve(req("172.32.0.1","203.0.113.7")),"just above the range");
        assertEquals("172.15.255.255",ip.resolve(req("172.15.255.255","203.0.113.7")),"just below the range");
        assertEquals("127.0.0.1",ip.resolve(req("127.0.0.1","203.0.113.7")),"a custom list replaces the loopback default");
    }
    @Test void ipv6RangesAndIpv4MappedPeers(){
        var ip=cidr("172.16.0.0/12,fd00::/8");
        assertEquals("203.0.113.7",ip.resolve(req("fd12:3456::5","203.0.113.7")));
        assertEquals("fe80::1",ip.resolve(req("fe80::1","203.0.113.7")),"outside the IPv6 range");
        assertEquals("203.0.113.7",ip.resolve(req("::ffff:172.20.0.4","203.0.113.7")),"IPv4-mapped peer is matched as IPv4");
        assertEquals("::ffff:8.8.8.8",ip.resolve(req("::ffff:8.8.8.8","203.0.113.7")),"mapped peer outside the range keeps the peer");
        assertEquals("2001:db8:0:0:0:0:0:7",ip.resolve(req("172.20.0.4","2001:db8::7")),"IPv6 client value passes, normalized");
    }
    @Test void cidrStillRequiresOneValidLiteral(){
        var ip=cidr("172.16.0.0/12");
        assertEquals("172.20.0.4",ip.resolve(req("172.20.0.4","203.0.113.7","198.51.100.1")),"multiple X-Real-IP headers are ignored");
        assertEquals("172.20.0.4",ip.resolve(req("172.20.0.4","unknown")));
        assertEquals("172.20.0.4",ip.resolve(req("172.20.0.4","1.2.3.4, 5.6.7.8")));
        assertEquals("172.20.0.4",ip.resolve(req("172.20.0.4","2001:db8::7%eth0")),"zone ids are not literals here");
        assertEquals("172.20.0.4",ip.resolve(req("172.20.0.4")),"XFF alone never counts");
    }
    @Test void ipv6SpellingsCollapseToOneKey(){
        var ip=cidr("172.16.0.0/12");
        var a=ip.resolve(req("172.20.0.4","2001:DB8::7"));
        assertEquals(a,ip.resolve(req("172.20.0.4","2001:db8:0:0:0:0:0:7")));
        assertEquals(a,ip.resolve(req("172.20.0.4","2001:0db8::0007")));
        assertEquals("203.0.113.7",ip.resolve(req("172.20.0.4","::ffff:203.0.113.7")),"a mapped client value counts as the IPv4 address");
    }
    @Test void invalidTrustedProxyEntriesFailStartup(){
        for(var bad:new String[]{"172.16.0.0/33","fd00::/129","172.16.0.1/12","0.0.0.0/0","::/0","proxy.local","172.16.0.0/","172.16.0.0/x","10.0.0.0/-1"})
            assertThrows(IllegalStateException.class,()->cidr(bad),bad);
        assertDoesNotThrow(()->cidr(" 10.0.0.5 , 172.16.0.0/12 ,fd00::/8,::1"));
    }
}
