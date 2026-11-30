package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.math.BigInteger;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class StockCostTest {
    @Test void halfUpOnlyAtReadAndZeroIsAKnownCost() {
        var c=StockCost.empty().receive(1,100L).receive(1,101L);
        assertEquals(101L,c.average());assertEquals(BigInteger.valueOf(201),c.numerator());assertEquals(BigInteger.ONE,c.denominator());
        assertEquals(0L,StockCost.empty().receive(10,0L).average());assertNull(StockCost.empty().average());
    }
    @Test void outboundPreservesExactUnitPriceAndNextReceiptUsesRemainingQuantity() {
        var c=StockCost.empty().receive(1,100L).receive(2,101L).remove(1);
        assertEquals(BigInteger.valueOf(604),c.numerator());assertEquals(BigInteger.valueOf(3),c.denominator());assertEquals(2,c.quantity());
        c=c.receive(1,104L);assertEquals(BigInteger.valueOf(916),c.numerator());assertEquals(BigInteger.valueOf(3),c.denominator());assertEquals(102L,c.average());
    }
    @Test void unknownOpeningOrAdjustmentCostIsFlaggedUntilThePoolIsExhausted() {
        var c=StockCost.empty().receive(5,null).receive(2,900L);assertNull(c.average());assertFalse(c.known());
        c=c.remove(7);assertTrue(c.known());assertEquals(250L,c.receive(3,250L).average());
    }
    @Test void arbitraryPrecisionAvoidsLongOverflowAndReducesFractions() {
        var c=StockCost.empty().receive(1000000,100000000L).receive(1000000,99999999L);
        assertEquals(100000000L,c.average());c=c.remove(1999999);assertEquals(BigInteger.valueOf(199999999),c.numerator());assertEquals(BigInteger.TWO,c.denominator());
    }
    @Test void randomOutboundNeverChangesTheExactUnitCost() {
        var random=new Random(38);
        for(int i=0;i<1000;i++) {
            var c=StockCost.empty().receive(2+random.nextInt(1000),(long)random.nextInt(100000000)).receive(2+random.nextInt(1000),(long)random.nextInt(100000000));
            var after=c.remove(1+random.nextInt((int)c.quantity()-1));
            assertEquals(c.numerator().multiply(after.denominator()).multiply(BigInteger.valueOf(after.quantity())),after.numerator().multiply(c.denominator()).multiply(BigInteger.valueOf(c.quantity())));
            assertEquals(c.average(),after.average());
        }
    }
    @Test void invalidQuantityAndPrecisionCapacityFailInsteadOfTruncating() {
        assertThrows(RuntimeException.class,()->StockCost.empty().remove(1));assertThrows(IllegalArgumentException.class,()->StockCost.empty().receive(0,1L));
        assertThrows(RuntimeException.class,()->new StockCost(BigInteger.TEN.pow(65),BigInteger.ONE,1,true));
    }
    @Test void saleAndRefundRestoreTheExactCostPoolWithoutRepeatedRounding() {
        var original=StockCost.empty().receive(1,100L).receive(2,101L);var exact=original.unit();var c=original;
        for(int i=0;i<100;i++) {c=c.remove(1).receiveExact(1,exact.numerator(),exact.denominator());assertEquals(original,c);}
    }
}
