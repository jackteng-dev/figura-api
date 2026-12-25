package dev.jackteng.figura.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class CalendarService {
    private final JdbcTemplate db;
    private final CatalogTranslationService translations;
    public CalendarService(JdbcTemplate db,CatalogTranslationService translations) {this.db=db;this.translations=translations;}
    public record Event(String type,String id,String productId,String title,String start,String end,
                        boolean allDay,boolean monthOnly,String month,boolean estimated,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String contentLocale,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<String> translatedFields) {
        public Event(String type,String id,String productId,String title,String start,String end,boolean allDay,boolean monthOnly,String month,boolean estimated) {this(type,id,productId,title,start,end,allDay,monthOnly,month,estimated,null,null);}
    }
    /** Only the public JSON calendar needs covers. Keep personal data and ICS on the original path. */
    public record Listing(@com.fasterxml.jackson.annotation.JsonUnwrapped Event event,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                          String thumbnailUrl) {}

    @Transactional(readOnly=true)
    public List<Listing> publicCalendar(String from, int months, String locale) {
        var entries = events(from, months, null, locale);
        var ids = entries.stream().map(Event::productId).filter(Objects::nonNull).distinct().toList();
        Map<String, String> covers = new HashMap<>();
        var query = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
        // Fetch only public references, in bounded batches. Older images may have no small variant.
        for (int i = 0; i < ids.size(); i += 500) {
            var batch = ids.subList(i, Math.min(i + 500, ids.size()));
            query.query("""
                    SELECT c.product_id, c.image_id, v.width
                    FROM product_image_cover c
                    JOIN catalog_product p ON p.id=c.product_id AND p.status='PUBLISHED'
                    JOIN product_image_gallery g ON g.product_id=c.product_id AND g.image_id=c.image_id
                    LEFT JOIN product_image_variant v ON v.image_id=c.image_id AND v.width=320
                    WHERE c.product_id IN (:ids)
                    """, Map.of("ids", batch), rs -> {
                String product = rs.getString("product_id");
                covers.put(product, "/api/catalog/products/" + product + "/image/" + rs.getString("image_id")
                        + (rs.getInt("width") == 320 ? "?width=320" : ""));
            });
        }
        return entries.stream().map(e -> new Listing(e, covers.get(e.productId()))).toList();
    }

    @Transactional(readOnly=true) public List<Event> events(String from,int months,String customer,String locale) {
        return events(from,months,customer).stream().map(e->localize(e,locale)).toList();
    }
    Event localize(Event e,String locale) {
        if(!translations.enabled()||e.productId()==null)return e; // Personal order snapshots remain authoritative Chinese.
        var rows=db.queryForList("SELECT title FROM catalog_product WHERE id=?",String.class,e.productId());if(rows.isEmpty())return e;
        String original=rows.get(0);var l=translations.title(e.productId(),original,locale);
        String title=e.title().startsWith(original)?l.fields().get("title")+e.title().substring(original.length()):e.title();
        return new Event(e.type(),e.id(),e.productId(),title,e.start(),e.end(),e.allDay(),e.monthOnly(),e.month(),e.estimated(),l.contentLocale(),l.translatedFields());
    }
    static LocalDate day(Object v) {return v instanceof java.sql.Date d?d.toLocalDate():(LocalDate)v;}
    static LocalDateTime time(Object v) {return v instanceof java.sql.Timestamp t?t.toLocalDateTime():(LocalDateTime)v;}
    private static String title(Map<String,Object> r) {return r.get("title")+("AI_CONCEPT".equals(r.get("content_origin"))?"（概念展示）":"");}
    private static boolean overlap(LocalDate from,LocalDate end,LocalDate a,LocalDate b) {return a.isBefore(end)&&!b.isBefore(from);}
    @Transactional(readOnly=true) public List<Event> events(String from,int months,String customer) {
        YearMonth month;try{month=from==null?YearMonth.now(ZoneId.of("Asia/Taipei")):YearMonth.parse(from);}catch(RuntimeException e){throw ReviewService.fail(400,"月份格式不正確");}
        if(months<1||months>6||month.getYear()<2000||month.getYear()>2100)throw ReviewService.fail(400,"月份範圍不正確");
        LocalDate start=month.atDay(1),end=month.plusMonths(months).atDay(1);var out=new ArrayList<Event>();
        for(var r:db.queryForList("SELECT id,title,content_origin,release_date,release_month FROM catalog_product WHERE status='PUBLISHED' AND ((release_date>=? AND release_date<?) OR (release_month>=? AND release_month<?)) ORDER BY id",start,end,month.toString(),month.plusMonths(months).toString())) {
            String id=(String)r.get("id");if(r.get("release_date")!=null){LocalDate d=day(r.get("release_date"));out.add(new Event("RELEASE",id,id,title(r),d.toString(),d.plusDays(1).toString(),true,false,null,false));}
            else if(r.get("release_month")!=null)out.add(new Event("RELEASE",id,id,title(r),null,null,true,true,(String)r.get("release_month"),false));
        }
        for(var r:db.queryForList("""
            SELECT b.id,b.product_id,p.title,p.content_origin,b.deadline_at,b.arrival_from,b.arrival_to,CURRENT_TIMESTAMP(6) db_now FROM preorder_batch b
            JOIN catalog_product p ON p.id=b.product_id WHERE p.status='PUBLISHED' AND b.status='OPEN'
            AND ((b.deadline_at>=? AND b.deadline_at<? AND b.deadline_at>CURRENT_TIMESTAMP(6)) OR (b.arrival_from<? AND b.arrival_to>=?)) ORDER BY b.id
            """,start,end,end,start)) {
            String id=(String)r.get("id"),product=(String)r.get("product_id");var deadline=time(r.get("deadline_at"));
            // Compare to DB time, matching the public OPEN/expiry contract.
            boolean future=deadline.isAfter(time(r.get("db_now")));
            if(future&&!deadline.toLocalDate().isBefore(start)&&deadline.toLocalDate().isBefore(end))out.add(timed("PREORDER_DEADLINE",id,product,title(r)+"・預購截止",deadline));
            LocalDate a=day(r.get("arrival_from")),b=day(r.get("arrival_to"));if(overlap(start,end,a,b))out.add(arrival("PREORDER_ARRIVAL",id,product,title(r)+"・預估到貨",a,b));
        }
        if(customer!=null)for(var r:db.queryForList("SELECT o.id,o.product_title title,p.content_origin,o.arrival_from,o.arrival_to,o.balance_due_at,o.balance_status FROM preorder_order o JOIN preorder_batch b ON b.id=o.batch_id JOIN catalog_product p ON p.id=b.product_id WHERE o.customer_id=? AND o.status IN ('PENDING','PAID') ORDER BY o.id",customer)) {
            String id=(String)r.get("id");LocalDate a=day(r.get("arrival_from")),b=day(r.get("arrival_to"));
            if(overlap(start,end,a,b))out.add(arrival("MY_PREORDER_ARRIVAL",id,null,"我的預購・"+title(r)+"・預估到貨",a,b));
            if("DUE".equals(r.get("balance_status"))&&r.get("balance_due_at")!=null){var d=time(r.get("balance_due_at"));if(!d.toLocalDate().isBefore(start)&&d.toLocalDate().isBefore(end))out.add(timed("BALANCE_DEADLINE",id,null,"我的預購・"+title(r)+"・尾款期限",d));}
        }
        out.sort(Comparator.comparing((Event e)->e.monthOnly()?e.month():e.start()).thenComparing(Event::type).thenComparing(Event::id));return List.copyOf(out);
    }
    private static Event timed(String type,String id,String product,String title,LocalDateTime d) {return new Event(type,id,product,title,d.atOffset(ZoneOffset.ofHours(8)).toString(),null,false,false,null,false);}
    private static Event arrival(String type,String id,String product,String title,LocalDate a,LocalDate b) {return new Event(type,id,product,title,a.toString(),b.plusDays(1).toString(),true,false,null,true);}

    public static String escape(String s) {return s.replace("\\","\\\\").replace("\r\n","\n").replace("\r","\n").replace("\n","\\n").replace(";","\\;").replace(",","\\,");}
    /** Fold UTF-8 octets without splitting a Unicode code point; continuation space counts toward 75. */
    public static String fold(String line) {
        var out=new StringBuilder();int bytes=0;
        for(int offset=0;offset<line.length();) {int cp=line.codePointAt(offset);String s=new String(Character.toChars(cp));int size=s.getBytes(StandardCharsets.UTF_8).length;
            if(bytes+size>75){out.append("\r\n ");bytes=1;}out.append(s);bytes+=size;offset+=Character.charCount(cp);}
        return out.append("\r\n").toString();
    }
    public static String ics(List<Event> events,Instant now) {
        var out=new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Figura//Calendar//ZH-TW\r\nCALSCALE:GREGORIAN\r\n");
        String stamp=DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(now);
        for(var e:events) {
            out.append("BEGIN:VEVENT\r\n").append(fold("UID:"+e.type()+"-"+e.id()+"@figura")).append("DTSTAMP:").append(stamp).append("\r\n").append(fold("SUMMARY:"+escape(e.title())));
            if(e.monthOnly()) {
                // RFC 5545 has no month precision: span the whole month as an all-day range and state that the day is
                // unknown, instead of inventing a release day or emitting a dateless VEVENT.
                var first=java.time.YearMonth.parse(e.month()).atDay(1);
                out.append("DTSTART;VALUE=DATE:").append(first.format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\n")
                   .append("DTEND;VALUE=DATE:").append(first.plusMonths(1).format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\n");
                out.append(fold("X-FIGURA-RELEASE-MONTH:"+e.month())).append(fold("DESCRIPTION:"+escape("僅知發售月份："+e.month()+"；日期未定")));
            } else if(e.allDay()) {
                out.append("DTSTART;VALUE=DATE:").append(LocalDate.parse(e.start()).format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\n");
                if(e.end()!=null)out.append("DTEND;VALUE=DATE:").append(LocalDate.parse(e.end()).format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\n");
            } else out.append("DTSTART:").append(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(OffsetDateTime.parse(e.start()).toInstant())).append("\r\n");
            if(e.estimated())out.append("X-FIGURA-ESTIMATED:TRUE\r\n");out.append("END:VEVENT\r\n");
        }
        return out.append("END:VCALENDAR\r\n").toString();
    }
}
