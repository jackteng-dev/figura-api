package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.FinancePayloads.Profile;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.fail;

/** Pure validation/calculation, no government invoice generation. */
public final class InvoiceRules {
    private InvoiceRules() {}
    public static boolean taxIdValid(String value) {
        if(value==null||!value.matches("[0-9]{8}")) return false;
        int[] weights={1,2,1,2,1,2,4,1};int sum=0;
        for(int i=0;i<8;i++) {int n=(value.charAt(i)-'0')*weights[i];sum+=n/10+n%10;}
        // MOF expanded checksum, effective 2023-04-01: divisible by 5, including the digit-7 exception.
        // https://www.fia.gov.tw/singlehtml/3?cntId=c4d9cff38c8642ef8872774ee9987283
        return sum%5==0||(value.charAt(6)=='7'&&(sum+1)%5==0);
    }
    public static boolean carrierValid(String type,String id) {
        if(type==null) return false;
        return switch(type) {
            case "NONE" -> id==null||id.isEmpty();
            case "MOBILE" -> id!=null&&id.matches("/[0-9A-Z+\\-.]{7}");
            case "CITIZEN" -> id!=null&&id.matches("[A-Z]{2}[0-9]{14}");
            case "MEMBER" -> id!=null&&id.matches("[A-Za-z0-9_-]{1,64}");
            default -> false;
        };
    }
    public static long tax(long total) {
        if(total<0)throw new IllegalArgumentException("Negative invoice amount");
        return BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(5)).divide(BigDecimal.valueOf(105),0,RoundingMode.HALF_UP).longValueExact();
    }
    private static boolean blank(String v) {return v==null||v.isBlank();}
    public static Map<String,Object> profile(Profile in,String customer) {
        if(!Set.of("PERSONAL","COMPANY","DONATION").contains(in.type())||!carrierValid(in.carrierType(),in.carrierId()))throw fail(400,"發票類型或載具格式不正確");
        if(in.type().equals("COMPANY")) {
            if(!taxIdValid(in.taxId())||blank(in.companyName())||!in.carrierType().equals("NONE")||!blank(in.donationCode()))throw fail(400,"公司發票須填有效統編與抬頭，不可混用載具或捐贈");
        } else if(!blank(in.taxId())||!blank(in.companyName()))throw fail(400,"非公司發票不可填統編或抬頭");
        if(in.type().equals("DONATION")) {
            if(in.donationCode()==null||!in.donationCode().matches("[0-9]{3,7}")||!in.carrierType().equals("NONE"))throw fail(400,"捐贈碼需 3–7 位數字且不可混用載具");
        } else if(!blank(in.donationCode()))throw fail(400,"非捐贈發票不可填捐贈碼");
        if(in.carrierType().equals("MEMBER")&&!customer.equals(in.carrierId()))throw fail(400,"會員載具只能使用本人會員編號");
        var out=new LinkedHashMap<String,Object>();out.put("type",in.type());out.put("carrierType",in.carrierType());
        out.put("carrierId",in.carrierId());out.put("taxId",in.taxId());out.put("companyName",blank(in.companyName())?null:in.companyName().trim());out.put("donationCode",in.donationCode());return out;
    }
}
