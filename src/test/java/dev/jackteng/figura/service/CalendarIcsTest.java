package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CalendarIcsTest {
    @Test void escapesAllTextDelimitersAndPreventsPropertyInjection() {
        assertEquals("a\\\\b\\;c\\,d\\ne\\nf",CalendarService.escape("a\\b;c,d\r\ne\rf"));
        var e=new CalendarService.Event("RELEASE","id",null,"標題\r\nATTENDEE:evil", "2026-12-05","2026-12-06",true,false,null,false);
        String out=CalendarService.ics(List.of(e),Instant.parse("2026-11-30T01:02:03Z"));
        assertTrue(out.contains("SUMMARY:標題\\nATTENDEE:evil\r\n"));assertFalse(out.contains("\r\nATTENDEE:"));
    }
    @Test void foldsAt75OctetsIncludingContinuationWhitespaceAndNeverSplitsUtf8() {
        for(String line:List.of("SUMMARY:"+"漢😀".repeat(100),"X:"+"a".repeat(400),"a".repeat(75),"字".repeat(25),"字".repeat(26))) {
            String folded=CalendarService.fold(line);assertTrue(folded.endsWith("\r\n"));
            for(String physical:folded.split("\r\n"))assertTrue(physical.getBytes(StandardCharsets.UTF_8).length<=75,physical);
            assertEquals(line+"\r\n",folded.replace("\r\n ",""));
            assertEquals(folded,new String(folded.getBytes(StandardCharsets.UTF_8),StandardCharsets.UTF_8));
        }
    }
    @Test void emitsUtcStampExclusiveAllDayEndAndMonthWithoutInventedDate() {
        var events=List.of(new CalendarService.Event("RELEASE","a",null,"日", "2026-12-05","2026-12-06",true,false,null,false),
                new CalendarService.Event("RELEASE","b",null,"月",null,null,true,true,"2026-12",false),
                new CalendarService.Event("PREORDER_DEADLINE","c",null,"截止","2026-12-05T12:30:00+08:00",null,false,false,null,false));
        String out=CalendarService.ics(events,Instant.parse("2026-11-30T01:02:03Z"));
        assertTrue(out.startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n"));assertTrue(out.contains("UID:RELEASE-a@figura\r\nDTSTAMP:20261130T010203Z"));
        assertTrue(out.contains("DTSTART;VALUE=DATE:20261205\r\nDTEND;VALUE=DATE:20261206\r\n"));
        String month=out.substring(out.indexOf("UID:RELEASE-b"),out.indexOf("UID:PREORDER_DEADLINE"));
        assertTrue(month.contains("X-FIGURA-RELEASE-MONTH:2026-12"));assertTrue(month.contains("DTSTART;VALUE=DATE:20261201\r\nDTEND;VALUE=DATE:20270101\r\n"));assertTrue(month.contains("日期未定"));assertFalse(out.contains("METHOD:"));
        assertTrue(out.contains("DTSTART:20261205T043000Z\r\n"));assertFalse(out.replace("\r\n","").contains("\n"));
    }
}
