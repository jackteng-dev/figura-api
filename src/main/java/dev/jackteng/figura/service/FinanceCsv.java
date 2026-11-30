package dev.jackteng.figura.service;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;

/** Strict four-column statement CSV, bounded before parsing. Quoted fields follow RFC 4180. */
public final class FinanceCsv {
    private FinanceCsv() {}
    public record StatementRow(String transactionId,long amountTwd,long feeTwd,OffsetDateTime settledAt) {}
    public static List<StatementRow> parse(String csv) {
        if(csv==null||csv.length()>1048576||csv.getBytes(StandardCharsets.UTF_8).length>1048576) throw FinanceSupport.fail(400,"CSV 超過 1 MB");
        var rows=new ArrayList<StatementRow>(); var ids=new HashSet<String>();
        String[] lines=csv.split("\\r?\\n",-1); int count=lines.length;
        if(count>0&&lines[count-1].isEmpty()) count--;
        if(count==0||!lines[0].equals("transaction_id,amount_twd,fee_twd,settled_at")) throw error(1);
        if(count-1>5000) throw FinanceSupport.fail(400,"CSV 超過 5,000 列（第 5002 行）");
        for(int i=1;i<count;i++) {
            try {
                var fields=fields(lines[i]);
                if(fields.size()!=4) throw new IllegalArgumentException();
                String id=fields.get(0);
                if(id.isBlank()||id.length()>48||!id.matches("[\\x21-\\x7e]+")||!ids.add(id)) throw new IllegalArgumentException();
                long amount=money(fields.get(1)),fee=money(fields.get(2));
                if(fee>amount) throw new IllegalArgumentException();
                var settled=OffsetDateTime.parse(fields.get(3));int year=FinanceSupport.local(settled).getYear();
                if(year<1000||year>9999)throw new IllegalArgumentException();
                rows.add(new StatementRow(id,amount,fee,settled));
            } catch(Exception e) { throw error(i+1); }
        }
        return List.copyOf(rows);
    }
    private static long money(String s) { if(!s.matches("0|[1-9][0-9]{0,11}")) throw new IllegalArgumentException();long n=Long.parseLong(s);if(n>100000000000L)throw new IllegalArgumentException();return n; }
    private static RuntimeException error(int line) { return FinanceSupport.fail(400,"CSV 第 "+line+" 行格式錯誤或交易編號重複"); }
    private static List<String> fields(String line) {
        var out=new ArrayList<String>(); int i=0;
        while(true) {
            var s=new StringBuilder();
            if(i<line.length()&&line.charAt(i)=='"') {
                i++; boolean closed=false;
                while(i<line.length()) { char c=line.charAt(i++); if(c=='"') { if(i<line.length()&&line.charAt(i)=='"') { s.append('"');i++; } else { closed=true;break; } } else s.append(c); }
                if(!closed||(i<line.length()&&line.charAt(i)!=',')) throw new IllegalArgumentException();
            } else { while(i<line.length()&&line.charAt(i)!=',') { char c=line.charAt(i++);if(c=='"'||c=='\r') throw new IllegalArgumentException();s.append(c); } }
            out.add(s.toString()); if(i==line.length()) break; i++;
            if(i==line.length()) {out.add("");break;}
        }
        return out;
    }
    public static String cell(Object value) {
        String s=value==null?"":value.toString();
        String trimmed=s.stripLeading();
        if(!trimmed.isEmpty()&&"=+-@".indexOf(trimmed.charAt(0))>=0||s.startsWith("\t")||s.startsWith("\r")||s.startsWith("\n")) s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }
    public static String line(Object... values) { return Arrays.stream(values).map(FinanceCsv::cell).collect(java.util.stream.Collectors.joining(","))+"\r\n"; }
}
