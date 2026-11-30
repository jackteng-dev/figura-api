package dev.jackteng.figura.service;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ReconMatchingTest {
    @Test void matchingUsesGrossAmountAndDistinguishesBothMissingSides() {
        assertEquals("MATCHED",ReconciliationService.match(105L,105L));
        assertEquals("AMOUNT_MISMATCH",ReconciliationService.match(105L,100L));
        assertEquals("MISSING_IN_STATEMENT",ReconciliationService.match(105L,null));
        assertEquals("MISSING_IN_SYSTEM",ReconciliationService.match(null,105L));
        assertEquals("MATCHED",ReconciliationService.match(0L,0L));
    }
}
