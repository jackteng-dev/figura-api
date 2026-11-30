package dev.jackteng.figura.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

/** Local, transactional simulation. MK numbers are not government invoice numbers. No I/O. */
@Component
public class MockInvoiceProvider implements InvoiceProvider {
    private final JdbcTemplate db;
    public MockInvoiceProvider(JdbcTemplate db) {this.db=db;}
    /** 只在呼叫端（付款、退款或員工補開）的交易內使用；JdbcTemplate 共用同一連線，FOR UPDATE 鎖到交易結束。 */
    @Override
    public Issued issue(String operationId,long amountTwd,long taxTwd,Map<String,Object> buyer) {
        long next=db.queryForObject("SELECT next_value FROM mock_invoice_sequence WHERE id=1 FOR UPDATE",Long.class);
        if(next>99999999)throw FinanceSupport.fail(409,"模擬發票號碼已用完");
        db.update("UPDATE mock_invoice_sequence SET next_value=next_value+1 WHERE id=1");
        return new Issued(String.format(Locale.ROOT,"MK%08d",next),"MOCK",true);
    }
    @Override public void voidInvoice(String operationId,String number,String reason) { requireMock(number); }
    @Override public void allowance(String operationId,String number,long amountTwd,String reason) { requireMock(number); }
    private void requireMock(String number) {if(!number.matches("MK[0-9]{8}"))throw new IllegalArgumentException("Only mock invoices supported");}
}
