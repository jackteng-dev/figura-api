package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PurchasingRulesTest {
    @Test void entirePoLifecycleAndPartialReceipts() {
        String s=PurchasingRules.transition("DRAFT","submit",1,1,false);assertEquals("SUBMITTED",s);
        s=PurchasingRules.transition(s,"approve",1,2,false);assertEquals("APPROVED",s);
        s=PurchasingRules.transition(s,"receipt",1,2,false);assertEquals("PARTIAL",s);
        s=PurchasingRules.transition(s,"receipt",1,2,false);assertEquals("PARTIAL",s);
        s=PurchasingRules.transition(s,"receipt",1,2,true);assertEquals("RECEIVED",s);
        assertEquals("CLOSED",PurchasingRules.transition(s,"close",1,2,true));
    }
    @Test void approvalRequiresADifferentStaffMember() {assertThrows(RuntimeException.class,()->PurchasingRules.transition("SUBMITTED","approve",17,17,false));}
    @Test void enumerateAllForbiddenPoEdgesAndCancellationRules() {
        Map<String,Set<String>> allowed=Map.of("submit",Set.of("DRAFT"),"approve",Set.of("SUBMITTED"),"cancel",Set.of("DRAFT","SUBMITTED"),"receipt",Set.of("APPROVED","PARTIAL"),"close",Set.of("RECEIVED"));
        for(String state:List.of("DRAFT","SUBMITTED","APPROVED","PARTIAL","RECEIVED","CLOSED","CANCELLED"))for(var edge:allowed.entrySet()) {
            if(edge.getValue().contains(state))assertDoesNotThrow(()->PurchasingRules.transition(state,edge.getKey(),1,2,true));
            else assertThrows(RuntimeException.class,()->PurchasingRules.transition(state,edge.getKey(),1,2,true),state+" -> "+edge.getKey());
        }
        assertThrows(RuntimeException.class,()->PurchasingRules.transition("RECEIVED","close",1,2,false));
    }
    @Test void stocktakeRequiresAllCountsAndOnlyPostsOnce() {
        assertThrows(RuntimeException.class,()->PurchasingRules.stocktake("OPEN","count",false));
        assertEquals("COUNTED",PurchasingRules.stocktake("OPEN","count",true));assertEquals("POSTED",PurchasingRules.stocktake("COUNTED","post",true));
        for(String state:List.of("OPEN","POSTED","CANCELLED"))assertThrows(RuntimeException.class,()->PurchasingRules.stocktake(state,"post",true));
        for(String state:List.of("OPEN","COUNTED"))assertEquals("CANCELLED",PurchasingRules.stocktake(state,"cancel",true));
        for(String state:List.of("POSTED","CANCELLED"))assertThrows(RuntimeException.class,()->PurchasingRules.stocktake(state,"cancel",true));
    }
}
