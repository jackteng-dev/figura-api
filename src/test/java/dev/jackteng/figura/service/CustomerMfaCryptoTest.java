package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class CustomerMfaCryptoTest {
    private final byte[] secret="12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    @Test void rfc6238VectorAndWindowReplay(){
        assertEquals("287082",StaffMfaService.totp(secret,1)); // RFC 6238 time=59, 6-digit truncation
        for(long step=99;step<=101;step++){
            String code=StaffMfaService.totp(secret,step);
            assertEquals(step,CustomerMfaCrypto.matchingStep(secret,code,100,0));
            assertEquals(-1,CustomerMfaCrypto.matchingStep(secret,code,100,step));
        }
        for(long step:new long[]{98,102})assertEquals(-1,CustomerMfaCrypto.matchingStep(secret,StaffMfaService.totp(secret,step),100,0));
        assertEquals(-1,CustomerMfaCrypto.matchingStep(secret,"12345",100,0));assertEquals(-1,CustomerMfaCrypto.matchingStep(secret,null,100,0));
    }
    @Test void envelopesUseUniqueNoncesAndOwnerDomainBinding(){
        var cipher=new CustomerMfaCrypto("unit-test-only-encryption-key-at-least-32");
        String a=cipher.encrypt("owner-a",secret),b=cipher.encrypt("owner-a",secret);assertNotEquals(a,b);assertArrayEquals(secret,cipher.decrypt("owner-a",a));
        assertThrows(IllegalStateException.class,()->cipher.decrypt("owner-b",a));
        assertThrows(IllegalStateException.class,()->new CustomerMfaCrypto("different-test-only-encryption-key-32").decrypt("owner-a",a));
        assertThrows(IllegalStateException.class,()->cipher.decrypt("owner-a","v1:AA=="));
        assertFalse(a.contains("1234567890"));
    }
    @Test void backupHashesAreKeyedAndBoundToTheOwner(){
        var cipher=new CustomerMfaCrypto("unit-test-only-encryption-key-at-least-32");
        assertEquals(cipher.hash("a","CODE"),cipher.hash("a","CODE"));assertNotEquals(cipher.hash("a","CODE"),cipher.hash("b","CODE"));
        assertNotEquals(cipher.hash("a","CODE"),new CustomerMfaCrypto("another-unit-test-only-secret-at-least32").hash("a","CODE"));
        assertEquals(64,cipher.hash("a","CODE").length());assertFalse(new CustomerMfaCrypto("").available());
    }
    @Test void secretBearingResponsesAndInputsRedactToString(){
        assertFalse(new CustomerMfaService.Setup("token-value","secret-value","uri-value").toString().contains("value"));
        assertFalse(new CustomerMfaService.BackupCodes(java.util.List.of("backup-value"),false).toString().contains("value"));
        assertFalse(new dev.jackteng.figura.controller.CustomerSecurityController.Disable("id","password-value","code-value").toString().contains("value"));
    }
    @Test void customerCommandsRejectClientSuppliedOwnerEvenWithLenientJackson(){
        var json=new com.fasterxml.jackson.databind.ObjectMapper().disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for(var type:java.util.List.of(dev.jackteng.figura.controller.CustomerSecurityController.Setup.class,dev.jackteng.figura.controller.CustomerSecurityController.Enable.class,dev.jackteng.figura.controller.CustomerSecurityController.Disable.class,dev.jackteng.figura.controller.CustomerSecurityController.Code.class,dev.jackteng.figura.controller.CustomerSecurityController.Login.class,dev.jackteng.figura.controller.CustomerSecurityController.Command.class))assertThrows(Exception.class,()->json.readValue("{\"customerId\":\"forged\"}",type));
    }
}
