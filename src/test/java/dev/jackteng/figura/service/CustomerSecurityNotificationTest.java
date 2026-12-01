package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CustomerSecurityNotificationTest {
    @Test void securityDefaultsIgnoreLegacyAndMarketingSwitches(){
        assertTrue(NotificationCenterService.defaultEnabled("SECURITY","INBOX",false,false,false));
        assertTrue(NotificationCenterService.defaultEnabled("SECURITY","EMAIL",false,false,false));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->NotificationCenterService.validatePreference("SECURITY","INBOX",false));
        assertDoesNotThrow(()->NotificationCenterService.validatePreference("SECURITY","EMAIL",false));
        assertFalse(NotificationCenterService.defaultEnabled("PROMOTION","EMAIL",true,true,true));
    }
    @Test void safeSecurityTextHasOnlyTimeAndCoarseMetadata()throws Exception{
        var payload=new ObjectMapper().readTree("{\"time\":\"2026-12-02T10:00\",\"clientSummary\":\"Chrome／Windows\",\"ipMasked\":\"192.0.2.0/24\",\"secret\":\"must-not-appear\"}");
        String[] text=NoticeText.of("SECURITY_LOGIN_NEW_DEVICE",payload);assertEquals("新裝置登入提醒",text[0]);assertTrue(text[1].contains("192.0.2.0/24"));assertTrue(text[1].contains("Chrome／Windows"));assertFalse(text[1].contains("must-not-appear"));
    }
}
