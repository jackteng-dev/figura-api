package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.I18nPayloads.*;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class I18nRulesTest {
    @Test void fallbackIsPerFieldAndOnlyApplicableFieldsDetermineCompleteness() {
        var original=new LinkedHashMap<String,String>();original.put("title","標題");original.put("description","說明");original.put("work",null);
        var partial=CatalogTranslationService.fallback(original,Map.of("title","Title"),"en");
        assertEquals("Title",partial.fields().get("title"));assertEquals("說明",partial.fields().get("description"));assertEquals("zh-Hant",partial.contentLocale());assertEquals(List.of("title"),partial.translatedFields());
        var full=CatalogTranslationService.fallback(original,Map.of("title","Title","description","Description"),"en");assertEquals("en",full.contentLocale());
        assertThrows(UnsupportedOperationException.class,()->full.fields().put("x","y"));
    }
    @Test void invalidLocalesAndChineseNeverUseTranslatedContent() {
        for(String locale:Arrays.asList(null,"","EN","en-US","ja_JP","fr","<script>","zh-Hant")) {
            var l=CatalogTranslationService.fallback(Map.of("title","中文"),Map.of("title","English"),locale);
            assertEquals("中文",l.fields().get("title"));assertEquals("zh-Hant",l.contentLocale());assertTrue(l.translatedFields().isEmpty());
        }
        assertEquals("ja",CatalogTranslationService.locale("ja"));
    }
    @Test void blankAndNullNormalizeToAbsentAndLimitsUseUtf16() {
        assertNull(CatalogTranslationService.text(" \t\n",120));assertNull(CatalogTranslationService.text(null,120));assertEquals("Title",CatalogTranslationService.text(" Title ",120));
        String emoji="😀".repeat(60);assertEquals(120,emoji.length());assertEquals(emoji,CatalogTranslationService.text(emoji,120));assertThrows(RuntimeException.class,()->CatalogTranslationService.text(emoji+"x",120));
        try(var factory=Validation.buildDefaultValidatorFactory()) {
            var validator=factory.getValidator();String id=UUID.randomUUID().toString();
            assertTrue(validator.validate(new ProductWrite(id,0,emoji,null,null,null)).isEmpty());
            assertFalse(validator.validate(new ProductWrite(id,0,emoji+"x",null,null,null)).isEmpty());
            assertFalse(validator.validate(new MasterWrite(id,0,"😀".repeat(51),null)).isEmpty());
        }
    }
    @Test void roundingUsesDecimalHalfUpWithCurrencySpecificScale() {
        assertEquals(new BigDecimal("12.35"),ExchangeRateService.reference(new BigDecimal("370.35"),new BigDecimal("30"),"USD"));
        assertEquals(new BigDecimal("1235"),ExchangeRateService.reference(new BigDecimal("246.9"),new BigDecimal("0.2"),"JPY"));
        assertEquals(new BigDecimal("0.00"),ExchangeRateService.reference(BigDecimal.ZERO,new BigDecimal("30"),"USD"));
    }
    @Test void ratePrecisionNeverRoundsAndLargeChangeIsStrictlyOverTwentyPercent() {
        assertEquals(new BigDecimal("30.12345600"),ExchangeRateService.rate(new BigDecimal("30.12345600")));
        for(String value:List.of("0","-1","1.1234567","1.123456789","1.000000000","10000000000"))assertThrows(RuntimeException.class,()->ExchangeRateService.rate(new BigDecimal(value)),value);
        assertFalse(ExchangeRateService.large(new BigDecimal("100"),new BigDecimal("120")));assertFalse(ExchangeRateService.large(new BigDecimal("100"),new BigDecimal("80")));
        assertTrue(ExchangeRateService.large(new BigDecimal("100"),new BigDecimal("120.000001")));assertTrue(ExchangeRateService.large(new BigDecimal("100"),new BigDecimal("79.99")));
    }
    @Test void effectiveTimestampsNormalizeOffsetsAndRejectUnsupportedDatabasePrecision() {
        var utc=java.time.OffsetDateTime.parse("2026-12-01T00:00:00Z");assertEquals(java.time.LocalDateTime.parse("2026-12-01T08:00:00"),ExchangeRateService.effective(utc));
        assertThrows(RuntimeException.class,()->ExchangeRateService.effective(utc.withNano(1)));
        assertThrows(RuntimeException.class,()->ExchangeRateService.effective(java.time.OffsetDateTime.MAX));
    }
    @Test void fingerprintsNormalizeButKeepContentTargetLocaleAndVersionDistinct() {
        var support=new FinanceSupport(null,new ObjectMapper(),null);
        var a=support.hash("PRODUCT","id","en",0,CatalogTranslationService.text(" title ",120),null);
        assertEquals(a,support.hash("PRODUCT","id","en",0,"title",null));
        for(Object[] values:List.of(new Object[]{"MASTER","id","en",0,"title",null},new Object[]{"PRODUCT","other","en",0,"title",null},new Object[]{"PRODUCT","id","ja",0,"title",null},new Object[]{"PRODUCT","id","en",1,"title",null},new Object[]{"PRODUCT","id","en",0,"title","description"}))assertNotEquals(a,support.hash(values));
        assertEquals(support.hash(ExchangeRateService.rate(new BigDecimal("30")).toPlainString()),support.hash(ExchangeRateService.rate(new BigDecimal("30.0000")).toPlainString()));
    }
    @Test void disabledPublicReadsNeverConsultTranslationOrRateTables() {
        var db=mock(JdbcTemplate.class);var service=new CatalogTranslationService(db,null,null,false);
        assertEquals("zh-Hant",service.title("id","中文","en").contentLocale());assertEquals("中文",service.masterName("id","中文","en"));
        assertTrue(new ExchangeRateService(db,null,false).publicRates().rates().isEmpty());verifyNoInteractions(db);
    }
}
