package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CustomerSecurityMetadataTest {
    @Test void userAgentIsReducedToFixedLabels(){
        assertEquals("Chrome／Windows",CustomerSecurityMetadata.summary("Mozilla/5.0 (Windows NT 10.0) Chrome/130.0 Safari/537.36 private-string"));
        assertEquals("Edge／Windows",CustomerSecurityMetadata.summary("Windows Chrome/130 Edg/130"));
        assertEquals("Figura App／Android",CustomerSecurityMetadata.summary("Figura App/3 (Android 15)"));
        assertEquals("Safari／iOS",CustomerSecurityMetadata.summary("iPhone Mac OS X Safari/605"));
        assertEquals("Unknown／Unknown",CustomerSecurityMetadata.summary(null));
        assertFalse(CustomerSecurityMetadata.summary("secret".repeat(10000)).contains("secret"));
    }
    @Test void masksOnlyLiteralsTo24Or48Bits(){
        assertEquals("192.168.2.0/24",CustomerSecurityMetadata.maskIp("192.168.2.139"));
        assertEquals("127.0.0.0/24",CustomerSecurityMetadata.maskIp("127.0.0.1"));
        assertEquals("2001:db8:abcd::/48",CustomerSecurityMetadata.maskIp("2001:db8:abcd:1234:1:2:3:4"));
        assertEquals("fe80:0:0::/48",CustomerSecurityMetadata.maskIp("fe80::1%eth0"));
        assertEquals("192.0.2.0/24",CustomerSecurityMetadata.maskIp("::ffff:192.0.2.89"));
        for(String bad:new String[]{null,"example.com","999.2.3.4","1.2.3","1.2.3.4:443","2001:::bad"})assertEquals("Unknown",CustomerSecurityMetadata.maskIp(bad));
    }
}
