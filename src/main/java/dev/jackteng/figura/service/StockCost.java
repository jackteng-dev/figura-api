package dev.jackteng.figura.service;

import java.math.BigInteger;

/** Exact rational total cost. Outbound stock preserves the unit price, including fractions. */
public record StockCost(BigInteger numerator, BigInteger denominator, long quantity, boolean known) {
    public StockCost {
        if (numerator.signum()<0 || denominator.signum()<=0 || quantity<0) throw new IllegalArgumentException("Invalid cost");
        var gcd=numerator.gcd(denominator); numerator=numerator.divide(gcd); denominator=denominator.divide(gcd);
        if(quantity==0) { numerator=BigInteger.ZERO;denominator=BigInteger.ONE;known=true; }
        // MySQL DECIMAL(65,0); fail the whole transaction rather than silently lose precision.
        if(numerator.toString().length()>65 || denominator.toString().length()>65) throw FinanceSupport.fail(409,"成本精度超過容量，請先核對");
    }
    public static StockCost empty() { return new StockCost(BigInteger.ZERO,BigInteger.ONE,0,true); }
    public StockCost receive(long qty, Long unitCost) {
        if(qty<=0 || unitCost!=null&&unitCost<0) throw new IllegalArgumentException("Invalid receipt cost");
        return receiveExact(qty,unitCost==null?null:BigInteger.valueOf(unitCost),BigInteger.ONE);
    }
    public StockCost receiveExact(long qty,BigInteger unitNumerator,BigInteger unitDenominator) {
        if(qty<=0 || unitDenominator.signum()<=0 || unitNumerator!=null&&unitNumerator.signum()<0)throw new IllegalArgumentException("Invalid receipt cost");
        if(unitNumerator==null)return new StockCost(numerator,denominator,Math.addExact(quantity,qty),false);
        return new StockCost(numerator.multiply(unitDenominator).add(denominator.multiply(BigInteger.valueOf(qty)).multiply(unitNumerator)),denominator.multiply(unitDenominator),Math.addExact(quantity,qty),known);
    }
    public StockCost remove(long qty) {
        if(qty<0 || qty>quantity) throw FinanceSupport.fail(409,"成本數量不足");
        if(qty==0) return this;
        return new StockCost(numerator.multiply(BigInteger.valueOf(quantity-qty)),denominator.multiply(BigInteger.valueOf(quantity)),quantity-qty,known);
    }
    public StockCost unit() {return !known||quantity==0?null:new StockCost(numerator,denominator.multiply(BigInteger.valueOf(quantity)),1,true);}
    /** Integer TWD, HALF_UP, only at the read/snapshot boundary. Unknown opening cost stays null. */
    public Long average() {
        if(!known || quantity==0) return null;
        var divisor=denominator.multiply(BigInteger.valueOf(quantity));
        var parts=numerator.divideAndRemainder(divisor);
        return parts[0].add(parts[1].shiftLeft(1).compareTo(divisor)>=0?BigInteger.ONE:BigInteger.ZERO).longValueExact();
    }
}
