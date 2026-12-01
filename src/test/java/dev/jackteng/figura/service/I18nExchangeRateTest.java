package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.I18nPayloads.RateWrite;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class I18nExchangeRateTest {
    final JdbcTemplate db=mock(JdbcTemplate.class);
    final FinanceSupport support=mock(FinanceSupport.class);
    final ExchangeRateService service=new ExchangeRateService(db,support,true);
    final LocalDateTime now=LocalDateTime.parse("2026-12-01T12:00:00");
    Map<String,Object> row(String id,String value,LocalDateTime effective,long sequence) {
        var row=new HashMap<String,Object>();row.put("id",id);row.put("currency","USD");row.put("twd_per_unit",new BigDecimal(value));row.put("effective_at",effective);
        row.put("sequence_no",sequence);row.put("note","reason");row.put("created_by",1);row.put("created_at",now);return row;
    }
    @Test void publicAndAdminUseTheSameDatabaseClockAndHistoryScheduledChangesAtTheBoundary() {
        var future=row("future","110",now.plusHours(1),2);
        when(db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class)).thenReturn(now,now,now.plusHours(1),now.plusHours(1));
        when(db.queryForList(startsWith("SELECT r.*"),eq(now))).thenReturn(List.of(row("current","100",now,1)));
        when(db.queryForList(startsWith("SELECT r.*"),eq(now.plusHours(1)))).thenReturn(List.of(future));
        when(db.queryForList(startsWith("SELECT * FROM exchange_rate ORDER BY"),eq(20),eq(0))).thenReturn(List.of(future));
        when(db.queryForObject("SELECT COUNT(*) FROM exchange_rate",Long.class)).thenReturn(2L);
        assertEquals("current",service.publicRates().rates().get(0).rateId());
        var before=service.admin(1,20);assertEquals("current",before.current().get(0).rateId());assertTrue(before.history().items().get(0).scheduled());
        assertEquals("future",service.publicRates().rates().get(0).rateId());
        var after=service.admin(1,20);assertEquals("future",after.current().get(0).rateId());assertFalse(after.history().items().get(0).scheduled());
        // SQL selection itself is exercised against MySQL in I18nCommerceIntegrationTest.
        verify(db,times(4)).queryForList(contains("n.effective_at<=? ORDER BY n.effective_at DESC,n.sequence_no DESC,n.id DESC LIMIT 1"),any(LocalDateTime.class));
    }
    @Test void firstFutureRateIsVisibleInHistoryWithoutInventingACurrentRate() {
        var future=row("future","110",now.plusHours(1),1);
        when(db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class)).thenReturn(now);
        when(db.queryForList(startsWith("SELECT * FROM exchange_rate ORDER BY"),eq(20),eq(0))).thenReturn(List.of(future));
        when(db.queryForObject("SELECT COUNT(*) FROM exchange_rate",Long.class)).thenReturn(1L);
        assertTrue(service.publicRates().rates().isEmpty());
        var admin=service.admin(1,20);
        assertTrue(admin.current().isEmpty());assertTrue(admin.history().items().get(0).scheduled());
    }
    RateWrite write(String value,LocalDateTime effective,boolean confirm) {
        return new RateWrite(UUID.randomUUID().toString(),"USD",new BigDecimal(value),effective==null?null:effective.atOffset(ZoneOffset.ofHours(8)),"reason",confirm);
    }
    @Test void writesCannotPrecedeLatestScheduledRateEvenWhenOmittingEffectiveTime() {
        when(db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class)).thenReturn(now);
        when(db.queryForList(startsWith("SELECT * FROM exchange_rate WHERE currency=? ORDER BY effective_at DESC"),eq("USD"))).thenReturn(List.of(row("scheduled","110",now.plusHours(1),2)));
        var actor=mock(CustomUserDetails.class);
        for(var command:List.of(write("111",now.plusMinutes(30),true),write("111",null,true)))
            assertEquals(409,assertThrows(ResponseStatusException.class,()->service.save(command,actor)).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->service.save(write("111",now.plusDays(30).plusNanos(1000),true),actor)).getStatusCode().value());
        verify(db,never()).update(anyString(),any(Object[].class));
    }
    @Test void largeChangeUsesThePrecedingScheduledRateAndThirtyDaysIsInclusive() {
        when(db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class)).thenReturn(now);
        when(db.queryForList(startsWith("SELECT * FROM exchange_rate WHERE currency=? ORDER BY effective_at DESC"),eq("USD"))).thenReturn(List.of(row("scheduled","110",now.plusHours(1),2)));
        when(db.queryForMap(eq("SELECT * FROM exchange_rate WHERE id=?"),anyString())).thenReturn(row("new","121",now.plusDays(30),3));
        var actor=mock(CustomUserDetails.class);
        var saved=service.save(write("121",now.plusDays(30),false),actor);assertTrue(saved.rate().scheduled());assertFalse(saved.replayed());
        verify(db).update(startsWith("INSERT INTO exchange_rate"),anyString(),eq("USD"),eq(new BigDecimal("121.00000000")),eq(now.plusDays(30)),eq("reason"),anyInt(),anyString(),isNull(),eq(new BigDecimal("110")),eq(3L));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.save(write("133",now.plusDays(30),false),actor)).getStatusCode().value());
    }
}
