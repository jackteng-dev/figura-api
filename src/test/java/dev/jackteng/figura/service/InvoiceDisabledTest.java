package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.FinancePayloads.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InvoiceDisabledTest {
    @Test void disabledFinanceDoesNotReadOrWriteOnPaymentOrRefund() {
        var ops=mock(FinanceSupport.class);var provider=mock(InvoiceProvider.class);var service=new InvoiceService(ops,provider,false,true);
        assertNull(service.atCheckout("customer",null));
        var oneOff = new dev.jackteng.figura.dto.CheckoutPayloads.InvoiceChoice(new Profile(0,"PERSONAL","NONE",null,null,null,null),false);
        assertEquals(404,assertThrows(ResponseStatusException.class,()->service.atCheckout("customer",oneOff)).getStatusCode().value());
        service.onPaid("STOCK","order");service.onRefunded("STOCK","order");
        verifyNoInteractions(provider,ops);
        assertEquals(404,assertThrows(ResponseStatusException.class,()->service.profile("customer",new Profile(0,"PERSONAL","NONE",null,null,null,null))).getStatusCode().value());
        verifyNoInteractions(provider,ops);
    }
    @Test void autoIssueHasIndependentOptIn() {
        var ops=mock(FinanceSupport.class);var provider=mock(InvoiceProvider.class);var service=new InvoiceService(ops,provider,true,false);
        service.onPaid("STOCK","order");service.onPaid("PREORDER","order");verifyNoInteractions(provider,ops);
    }
}
