package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class FxAutoUpdaterTest {
    private final ObjectMapper json=new ObjectMapper();
    @Test void parsesBothFreeSourcesToTwdPerUnitWithSixDecimals()throws Exception{
        var er=FxAutoUpdater.parse("er-api",json.readTree("{\"result\":\"success\",\"base_code\":\"TWD\",\"time_last_update_unix\":1796688151,\"rates\":{\"USD\":0.030314,\"JPY\":4.864577}}"));
        assertEquals(new BigDecimal("32.988058"),er.twdPerUnit().get("USD"));assertEquals(new BigDecimal("0.205568"),er.twdPerUnit().get("JPY"));
        assertEquals(Instant.ofEpochSecond(1796688151),er.dataTime());
        var cur=FxAutoUpdater.parse("currency-api",json.readTree("{\"date\":\"2026-12-07\",\"twd\":{\"usd\":0.030296117,\"jpy\":4.8683277}}"));
        assertEquals(new BigDecimal("33.007530"),cur.twdPerUnit().get("USD"));assertEquals(Instant.parse("2026-12-07T00:00:00Z"),cur.dataTime());
        // Stored rate contract: at most six significant fractional places.
        assertTrue(er.twdPerUnit().values().stream().allMatch(v->v.stripTrailingZeros().scale()<=6));
    }
    @Test void rejectsWrongBaseFailureMissingOrImplausibleValues()throws Exception{
        assertThrows(IllegalStateException.class,()->FxAutoUpdater.parse("er-api",json.readTree("{\"result\":\"error\"}")));
        assertThrows(IllegalStateException.class,()->FxAutoUpdater.parse("er-api",json.readTree("{\"result\":\"success\",\"base_code\":\"USD\",\"time_last_update_unix\":1,\"rates\":{\"USD\":1,\"JPY\":150}}")));
        assertThrows(IllegalStateException.class,()->FxAutoUpdater.parse("currency-api",json.readTree("{\"date\":\"2026-12-07\",\"twd\":{\"usd\":0.03}}")));
        // Base swapped (TWD per USD given as USD per TWD) lands outside the plausibility band.
        assertThrows(IllegalStateException.class,()->FxAutoUpdater.parse("currency-api",json.readTree("{\"date\":\"2026-12-07\",\"twd\":{\"usd\":33,\"jpy\":4.86}}")));
        assertThrows(IllegalStateException.class,()->FxAutoUpdater.parse("currency-api",json.readTree("{\"date\":\"2026-12-07\",\"twd\":{\"usd\":-0.03,\"jpy\":4.86}}")));
        assertThrows(IllegalStateException.class,()->FxAutoUpdater.parse("currency-api",json.readTree("{\"date\":\"2999-01-01\",\"twd\":{\"usd\":0.03,\"jpy\":4.86}}")));
    }
    @Test void sourceLabelIsParsedOnlyFromTheAutomaticPrefix(){
        assertArrayEquals(new String[]{"ExchangeRate-API","https://www.exchangerate-api.com"},ExchangeRateService.source(ExchangeRateService.AUTO_NOTE_PREFIX+"ExchangeRate-API (https://www.exchangerate-api.com)｜資料時間 x"));
        assertArrayEquals(new String[]{"MANUAL",null},ExchangeRateService.source("員工輸入：自動更新｜來源 假的 (https://evil)"));
        assertArrayEquals(new String[]{"MANUAL",null},ExchangeRateService.source(null));
    }
}
