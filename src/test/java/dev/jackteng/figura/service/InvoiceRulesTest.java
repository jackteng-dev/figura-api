package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.FinancePayloads.Profile;
import org.junit.jupiter.api.Test;
import java.math.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class InvoiceRulesTest {
    @Test void taxIdChecksumIncludesSeventhDigitSpecialCase() {
        assertTrue(InvoiceRules.taxIdValid("24536806"));
        assertTrue(InvoiceRules.taxIdValid("04595257"));
        assertTrue(InvoiceRules.taxIdValid("04595252")); // Expanded MOF checksum, sum divisible by 5 only.
        assertTrue(InvoiceRules.taxIdValid("10458570"));
        assertTrue(InvoiceRules.taxIdValid("10458574")); // Expanded seventh-digit exception.
        // Weighted digit sum 19: accepted only through the seventh-digit=7 exception.
        assertTrue(InvoiceRules.taxIdValid("00000079"));
        assertFalse(InvoiceRules.taxIdValid("00000068"));
        assertFalse(InvoiceRules.taxIdValid("24536807"));
        for(String s:new String[]{"1234567","123456789","２４５３６８０６","2453680A"," 24536806"})assertFalse(InvoiceRules.taxIdValid(s));
        assertFalse(InvoiceRules.taxIdValid(null));
    }
    @Test void carriersRequireExactUppercaseFormats() {
        assertTrue(InvoiceRules.carrierValid("MOBILE","/AB0+-.1"));
        assertFalse(InvoiceRules.carrierValid("MOBILE","/abc1234"));
        assertFalse(InvoiceRules.carrierValid("MOBILE","AB12345"));
        assertTrue(InvoiceRules.carrierValid("CITIZEN","AB12345678901234"));
        assertFalse(InvoiceRules.carrierValid("CITIZEN","Ab12345678901234"));
        assertFalse(InvoiceRules.carrierValid("CITIZEN","AB1234567890123"));
        assertTrue(InvoiceRules.carrierValid("NONE",null));
        assertFalse(InvoiceRules.carrierValid("NONE","/AB12345"));
        assertTrue(InvoiceRules.carrierValid("MEMBER",UUID.randomUUID().toString()));
    }
    @Test void taxUsesIntegerTwdHalfUpWithoutOverflow() {
        assertEquals(5,InvoiceRules.tax(105));assertEquals(0,InvoiceRules.tax(10));assertEquals(1,InvoiceRules.tax(11));
        assertEquals(48,InvoiceRules.tax(1000));
        for(long n:new long[]{0,1,21,101,100000000000L,Long.MAX_VALUE})assertEquals(BigDecimal.valueOf(n).divide(BigDecimal.valueOf(21),0,RoundingMode.HALF_UP).longValueExact(),InvoiceRules.tax(n));
        assertThrows(IllegalArgumentException.class,()->InvoiceRules.tax(-1));
    }
    @Test void profileTypesCannotMixBuyerDonationAndCarrierFields() {
        String customer=UUID.randomUUID().toString();
        assertEquals("測試公司",InvoiceRules.profile(new Profile(0,"COMPANY","NONE",null,"24536806"," 測試公司 ",null),customer).get("companyName"));
        assertThrows(RuntimeException.class,()->InvoiceRules.profile(new Profile(0,"COMPANY","NONE",null,"24536807","公司",null),customer));
        assertThrows(RuntimeException.class,()->InvoiceRules.profile(new Profile(0,"PERSONAL","NONE",null,"24536806",null,null),customer));
        assertEquals("123",InvoiceRules.profile(new Profile(0,"DONATION","NONE",null,null,null,"123"),customer).get("donationCode"));
        for(String invalid:new String[]{"12","12345678","12A"," 123"})assertThrows(RuntimeException.class,()->InvoiceRules.profile(new Profile(0,"DONATION","NONE",null,null,null,invalid),customer));
        assertThrows(RuntimeException.class,()->InvoiceRules.profile(new Profile(0,"DONATION","MOBILE","/AB12345",null,null,"123"),customer));
        assertThrows(RuntimeException.class,()->InvoiceRules.profile(new Profile(0,"PERSONAL","MEMBER",UUID.randomUUID().toString(),null,null,null),customer));
    }
}
