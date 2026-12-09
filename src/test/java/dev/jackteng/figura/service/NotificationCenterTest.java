package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.NotificationCenterPayloads.Device;
import dev.jackteng.figura.dto.OidcPayloads.Start;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationCenterTest {
    @Test void aesGcmEncryptsAllCredentialsWithUniqueNonceAndOwnerBinding(){
        var cipher=new PushDeviceCipher("unit-test-only-random-private-secret-32chars");String plain="{\"endpoint\":\"https://push.example.test/secret\",\"p256dh\":\"secret-key\",\"auth\":\"secret-auth\"}";
        String a=cipher.encrypt("owner","device",plain),b=cipher.encrypt("owner","device",plain);assertNotEquals(a,b);assertFalse(a.contains("secret"));assertEquals(plain,cipher.decrypt("owner","device",a));
        assertThrows(Exception.class,()->cipher.decrypt("other","device",a));assertThrows(Exception.class,()->cipher.decrypt("owner","other",a));byte[] bytes=java.util.Base64.getDecoder().decode(a);bytes[bytes.length-1]^=1;
        assertThrows(Exception.class,()->cipher.decrypt("owner","device",java.util.Base64.getEncoder().encodeToString(bytes)));assertThrows(Exception.class,()->cipher.decrypt("owner","device","bad"));
    }
    @Test void endpointMaskOnlyRevealsLastSix(){assertEquals("******123456",PushDeviceCipher.mask("https://private.example.test/secret123456"));assertEquals("******123456",PushDeviceCipher.mask("fcm-secret123456"));}
    @Test void transactionInboxCannotBeDisabledAndPromotionDefaultsOff(){
        for(String category:NotificationCenterService.CATEGORIES)for(String channel:NotificationCenterService.CHANNELS){
            if(channel.equals("INBOX")&&(category.equals("ORDER")||category.equals("PREORDER")||category.equals("SECURITY")))assertThrows(ResponseStatusException.class,()->NotificationCenterService.validatePreference(category,channel,false));
            else assertDoesNotThrow(()->NotificationCenterService.validatePreference(category,channel,false));
            assertDoesNotThrow(()->NotificationCenterService.validatePreference(category,channel,true));
            if(category.equals("PROMOTION"))assertFalse(NotificationCenterService.defaultEnabled(category,channel,true,true,true));
        }
        assertThrows(ResponseStatusException.class,()->NotificationCenterService.validatePreference("UNKNOWN","PUSH",true));
        assertFalse(NotificationCenterService.defaultEnabled("ORDER","EMAIL",false,true,true));assertFalse(NotificationCenterService.defaultEnabled("PRODUCT_ALERT","EMAIL",true,true,false));
    }
    @Test void disabledPushKeyReturns404BeforeDatabaseAccessAndConfigHidesKeys(){
        var db=mock(JdbcTemplate.class);var cipher=new PushDeviceCipher("");var env=new MockEnvironment().withProperty("shop.push.web.enabled","true").withProperty("shop.push.web.public-key","public").withProperty("shop.push.web.private-key","private");
        var service=new NotificationCenterService(db,new ObjectMapper(),cipher,mock(EmailSender.class),env,mock(FulfillmentMapper.class));
        var error=assertThrows(ResponseStatusException.class,()->service.register("owner",new Device()));assertEquals(404,error.getStatusCode().value());assertEquals("推播尚未啟用",error.getReason());assertEquals(java.util.Map.of("enabled",false),service.pushConfig());verifyNoInteractions(db);
    }
    @Test void configuredPushOnlyExposesPublicKey(){var env=new MockEnvironment().withProperty("shop.push.web.enabled","true").withProperty("shop.push.web.public-key","public").withProperty("shop.push.web.private-key","private");var service=new NotificationCenterService(mock(JdbcTemplate.class),new ObjectMapper(),new PushDeviceCipher("x".repeat(32)),mock(EmailSender.class),env,mock(FulfillmentMapper.class));assertEquals(java.util.Map.of("enabled",true,"publicKey","public","fcmEnabled",false,"delivery","MOCK"),service.pushConfig());}
    @Test void fcmOnlyConfigDoesNotExposeWebPush(){var env=new MockEnvironment().withProperty("shop.push.fcm.enabled","true").withProperty("shop.push.provider","real");var service=new NotificationCenterService(mock(JdbcTemplate.class),new ObjectMapper(),new PushDeviceCipher("x".repeat(32)),mock(EmailSender.class),env,mock(FulfillmentMapper.class));assertEquals(java.util.Map.of("enabled",false,"fcmEnabled",true,"delivery","REAL"),service.pushConfig());}
    @Test void disabledWorkerDoesNotTouchDatabaseOrProvider(){var db=mock(JdbcTemplate.class);var provider=mock(PushRouter.class);var dispatcher=new PushDispatcher(db,provider,new PushDeviceCipher("x".repeat(32)),false);assertFalse(dispatcher.expandOne());assertFalse(dispatcher.runOne());verifyNoInteractions(db,provider);}
    @Test void disabledOidcDoesNotTouchDatabaseRedisOrProviders(){var db=mock(JdbcTemplate.class);var redis=mock(StringRedisTemplate.class);var tokens=mock(OidcTokens.class);var s=new OidcService(new OidcSettings(new MockEnvironment()),tokens,redis,mock(CustomerSessionService.class),db,new ObjectMapper(),mock(FulfillmentMapper.class),mock(PlatformTransactionManager.class),mock(dev.jackteng.figura.utils.JwtUtil.class));assertTrue(s.providers(false).isEmpty());assertEquals(404,assertThrows(ResponseStatusException.class,()->s.start("google",new Start("LOGIN","/shop",null,false,null),false,null,null,"127.0.0.1",null)).getStatusCode().value());assertEquals(404,assertThrows(ResponseStatusException.class,()->s.identities("owner")).getStatusCode().value());verifyNoInteractions(db,redis,tokens);}
    @Test void secretRequestObjectsCannotLeakValuesViaToString(){var d=new Device();d.endpoint="secret-endpoint";d.auth="secret-auth";assertFalse(d.toString().contains("secret"));var p=new dev.jackteng.figura.dto.OidcPayloads.Reauth();p.password="secret-password";assertFalse(p.toString().contains("secret"));}
}
