package dev.jackteng.figura.service;

/** Pure state rules shared by transactional commands and unit tests. */
public final class PurchasingRules {
    private PurchasingRules() {}
    public static String transition(String state,String action,int creator,int actor,boolean complete) {
        return switch(action) {
            case "submit" -> { require("DRAFT".equals(state)); yield "SUBMITTED"; }
            case "approve" -> { require("SUBMITTED".equals(state)&&creator!=actor); yield "APPROVED"; }
            case "cancel" -> { require("DRAFT".equals(state)||"SUBMITTED".equals(state)); yield "CANCELLED"; }
            case "receipt" -> { require("APPROVED".equals(state)||"PARTIAL".equals(state)); yield complete?"RECEIVED":"PARTIAL"; }
            case "close" -> { require("RECEIVED".equals(state)&&complete); yield "CLOSED"; }
            default -> throw FinanceSupport.fail(400,"不支援的採購動作");
        };
    }
    public static String stocktake(String state,String action,boolean complete) {
        return switch(action) {
            case "count" -> { require("OPEN".equals(state)&&complete); yield "COUNTED"; }
            case "post" -> { require("COUNTED".equals(state)&&complete); yield "POSTED"; }
            case "cancel" -> { require("OPEN".equals(state)||"COUNTED".equals(state)); yield "CANCELLED"; }
            default -> throw FinanceSupport.fail(400,"不支援的盤點動作");
        };
    }
    private static void require(boolean valid) { if(!valid) throw FinanceSupport.fail(409,"目前狀態不可操作（審核者須與建立者不同）"); }
}
