package dev.jackteng.figura.service;

import java.util.Map;

/** Provider boundary. A real adapter requires an outbox/reconciliation design before use. */
public interface InvoiceProvider {
    record Issued(String number,String provider,boolean mock) {}
    Issued issue(String operationId,long amountTwd,long taxTwd,Map<String,Object> buyer);
    void voidInvoice(String operationId,String number,String reason);
    void allowance(String operationId,String number,long amountTwd,String reason);
}
