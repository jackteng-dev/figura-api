package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CustomerLoginLockoutTest {
    private CustomerLoginLockoutService service(StringRedisTemplate redis,MockEnvironment env){return new CustomerLoginLockoutService(redis,env,"unit-test-only-jwt-key-at-least-32-characters");}
    @Test void identifierKeysAreNormalizedKeyedAndContainNoContactInformation(){
        var s=service(mock(StringRedisTemplate.class),new MockEnvironment());
        assertEquals(s.identifierKey(" Person@Example.TEST "),s.identifierKey("person@example.test"));
        assertEquals(s.identifierKey("+886 912-345-678"),s.identifierKey("0912345678"));
        // Review fix: Unicode spaces and phone punctuation cannot mint new counters.
        assertEquals(s.identifierKey("\u20030912-345-678\u2003"),s.identifierKey("0912345678"));
        assertEquals(s.identifierKey("(0912) 345\u3000678"),s.identifierKey("0912345678"));
        assertEquals(s.identifierKey("\u2003Person@Example.TEST"),s.identifierKey("person@example.test"));
        assertFalse(s.identifierKey("person@example.test").contains("person"));assertFalse(s.identifierKey("0912345678").contains("0912345678"));
        assertNotEquals(s.identifierKey("a@example.test"),s.identifierKey("b@example.test"));
        assertNotEquals(s.identifierKey("a@example.test"),new CustomerLoginLockoutService(mock(StringRedisTemplate.class),new MockEnvironment(),"different-unit-key").identifierKey("a@example.test"));
    }
    @Test void defaultOnRejectsBeforeAnyOtherRedisWorkAndOffDoesNothing(){
        var redis=mock(StringRedisTemplate.class);when(redis.hasKey(anyString())).thenReturn(true);var s=service(redis,new MockEnvironment());
        assertEquals(429,assertThrows(CustomerLoginLockoutService.Locked.class,()->s.before("unknown@example.test")).getStatusCode().value());verify(redis).hasKey(s.identifierKey("unknown@example.test")+":locked");verifyNoMoreInteractions(redis);
        var disabled=service(redis,new MockEnvironment().withProperty("shop.security.login-lockout.enabled","false"));clearInvocations(redis);disabled.before("a");assertFalse(disabled.failed("a"));disabled.success("a");verifyNoInteractions(redis);
    }
    @Test void failureAndSuccessShareTheSameHashedKeysAcrossRealms(){
        var redis=mock(StringRedisTemplate.class);var s=service(redis,new MockEnvironment());String k=s.identifierKey("a@example.test");
        when(redis.execute(any(RedisScript.class),eq(List.of(k+":fails",k+":locked")),any(Object[].class))).thenReturn(1L);
        assertTrue(s.failed("A@EXAMPLE.TEST"));s.success("a@example.test");verify(redis).delete(List.of(k+":fails",k+":locked"));
    }
}
