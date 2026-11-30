package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ReconCsvTest {
    private static final String HEADER="transaction_id,amount_twd,fee_twd,settled_at\r\n";
    @Test void parsesExactHeaderQuotedFieldsAndOffsets() {
        var rows=FinanceCsv.parse(HEADER+"\"MOCK-1\",105,5,2026-11-30T12:00:00+08:00\r\n");
        assertEquals(1,rows.size());assertEquals("MOCK-1",rows.get(0).transactionId());assertEquals(105,rows.get(0).amountTwd());
        assertEquals(5,rows.get(0).feeTwd());assertEquals(8*3600,rows.get(0).settledAt().getOffset().getTotalSeconds());
        assertTrue(FinanceCsv.parse(HEADER).isEmpty());
    }
    @Test void invalidRowsIdentifyLineAndRejectWholeStatement() {
        for(String line:new String[]{"a,1.0,0,2026-11-30T00:00:00Z","a,-1,0,2026-11-30T00:00:00Z","a,1,2,2026-11-30T00:00:00Z",
                "a,1,0,2026-02-30T00:00:00Z","a,1,0,2026-11-30","a,1,0,2026-11-30T00:00:00Z,extra","\"a,1,0,2026-11-30T00:00:00Z",
                "a,01,0,2026-11-30T00:00:00Z","a,100000000001,0,2026-11-30T00:00:00Z","a,1,0,+10000-11-30T00:00:00Z","a,1,0,2026-11-30T00:00:00Z\n\n"}) {
            var e=assertThrows(ResponseStatusException.class,()->FinanceCsv.parse(HEADER+line));assertTrue(e.getReason().contains("行"));
        }
        var e=assertThrows(ResponseStatusException.class,()->FinanceCsv.parse(HEADER+"a,1,0,2026-11-30T00:00:00Z\na,2,0,2026-11-30T00:00:00Z"));
        assertTrue(e.getReason().contains("第 3 行"));
        assertThrows(ResponseStatusException.class,()->FinanceCsv.parse("amount_twd,transaction_id,fee_twd,settled_at\n"));
    }
    @Test void hardLimitsApplyToUtf8BytesAndDataRows() {
        var b=new StringBuilder(HEADER);for(int i=0;i<5000;i++)b.append(i).append(",1,0,2026-11-30T00:00:00Z\n");
        assertEquals(5000,FinanceCsv.parse(b.toString()).size());
        assertThrows(ResponseStatusException.class,()->FinanceCsv.parse(b+"extra,1,0,2026-11-30T00:00:00Z"));
        assertThrows(ResponseStatusException.class,()->FinanceCsv.parse(HEADER+"模擬".repeat(180000)));
    }
    @Test void exportQuotesEveryCellAndPrefixesSpreadsheetFormulas() {
        for(String s:new String[]{"=1+1","+SUM(A1)","-123","@formula","  =1","\tcmd","\r=1"})assertTrue(FinanceCsv.cell(s).startsWith("\"'"));
        assertEquals("\"a,\"\"b\"\"\"",FinanceCsv.cell("a,\"b\""));assertEquals("\"safe\"",FinanceCsv.cell("safe"));
        assertEquals("\"\"",FinanceCsv.cell(null));assertEquals("\"105\",\"模擬\"\r\n",FinanceCsv.line(105,"模擬"));
    }
}
