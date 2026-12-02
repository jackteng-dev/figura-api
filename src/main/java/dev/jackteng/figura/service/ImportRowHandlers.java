package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

@Component
public class ImportRowHandlers {
    private final Map<String,ImportRowHandler> handlers=new HashMap<>();
    public ImportRowHandlers(List<ImportRowHandler> handlers) {for(var h:handlers)if(this.handlers.put(h.type(),h)!=null)throw new IllegalStateException("Duplicate import type");}
    public ImportRowHandler get(String type) {var h=handlers.get(type);if(h==null)throw fail(400,"不支援的匯入類型");return h;}
    public static String requestId(String job,int row) {return UUID.nameUUIDFromBytes(("figura-import:"+job+":"+row).getBytes(StandardCharsets.UTF_8)).toString();}
    static String note(String job,int row) {return "匯入工作 "+job+" 第 "+row+" 列";}

    abstract static class Base implements ImportRowHandler {
        final JdbcTemplate db;
        Base(JdbcTemplate db){this.db=db;}
        public Map<String,String> normalize(Map<String,String> input) {
            if(!input.keySet().equals(new HashSet<>(headers())))throw fail(400,"欄位必須為 "+String.join(",",headers()));
            var out=new LinkedHashMap<String,String>();
            for(String h:headers()) {String v=input.get(h).trim();if(v.isEmpty())throw fail(400,h+" 為必填");out.put(h,v);}
            if(out.containsKey("skuCode"))out.put("skuCode",code(out.get("skuCode"),"[A-Za-z0-9_-]{1,64}","skuCode"));
            validate(out);return out;
        }
        abstract void validate(Map<String,String> row);
        public String key(Map<String,String> row){return row.get("skuCode");}
        Map<String,Object> sku(Map<String,String> row) {return one("SELECT s.id,s.product_id,s.price_twd,p.version product_version,p.status,i.version inventory_version,i.quantity,i.reserved FROM catalog_sku s JOIN catalog_product p ON p.id=s.product_id JOIN sku_inventory i ON i.sku_id=s.id WHERE s.code=?",row.get("skuCode"));}
        Map<String,Object> one(String sql,Object... args) {var r=db.queryForList(sql,args);if(r.isEmpty())throw fail(400,"參照不存在");return r.get(0);}
        public void references(Map<String,String> row){sku(row);}
        public Object current(Map<String,String> row){return camel(sku(row));}
    }
    static String code(String v,String regex,String name) {if(!v.matches(regex))throw fail(400,name+" 格式不正確");return v.toUpperCase(Locale.ROOT);}
    static long integer(String v,long min,long max,String name) {
        if(!v.matches("-?(0|[1-9][0-9]{0,11})"))throw fail(400,name+" 必須為整數");
        try {long n=Long.parseLong(v);if(n<min||n>max)throw new NumberFormatException();return n;}
        catch(NumberFormatException e){throw fail(400,name+" 超過範圍");}
    }
    static boolean bool(String v) {if(!v.equalsIgnoreCase("true")&&!v.equalsIgnoreCase("false"))throw fail(400,"enabled 必須為 true 或 false");return Boolean.parseBoolean(v);}

    @Component public static class Inventory extends Base {
        private final InventoryService service;
        public Inventory(JdbcTemplate db,InventoryService service){super(db);this.service=service;}
        public String type(){return "INVENTORY_ADJUST";}public String permission(){return "inventory.adjust";}
        public List<String> headers(){return List.of("skuCode","delta","reason","note");}
        void validate(Map<String,String> r) {
            long delta=integer(r.get("delta"),-1000000,1000000,"delta");String reason=r.get("reason");
            if(delta==0||!Set.of("RESTOCK","CORRECTION","DAMAGE").contains(reason)||reason.equals("RESTOCK")&&delta<0||reason.equals("DAMAGE")&&delta>0)throw fail(400,"調整數量不可為零，且需符合異動原因");
            if(r.get("note").length()>420)throw fail(400,"note 最多 420 字元（保留匯入稽核註記）");
        }
        public Object current(Map<String,String> r) {var out=camel(sku(r));out.put("available",num(out.get("quantity"))-num(out.get("reserved")));return out;}
        public Map<String,Object> proposed(Map<String,String> r,Object current) {
            var out=new LinkedHashMap<String,Object>(r);
            if(current instanceof Map<?,?> c) {
                try{long quantity=num(c.get("quantity"))+Long.parseLong(r.get("delta"));out.put("quantity",quantity);out.put("available",quantity-num(c.get("reserved")));}
                catch(NumberFormatException ignored){/* Invalid rows retain the original validation error. */}
            }return out;
        }
        public Object apply(Map<String,String> r,String request,String note,CustomUserDetails actor) {
            var s=sku(r);return service.adjust((String)s.get("product_id"),(String)s.get("id"),new InventoryPayloads.Adjust(request,(int)num(s.get("inventory_version")),Integer.valueOf(r.get("delta")),r.get("reason"),note+"；"+r.get("note")),actor);
        }
    }
    @Component public static class Price extends Base {
        private final CatalogService service;
        public Price(JdbcTemplate db,CatalogService service){super(db);this.service=service;}
        public String type(){return "SKU_PRICE";}public String permission(){return "catalog.write.update";}
        public List<String> headers(){return List.of("skuCode","priceTwd");}
        void validate(Map<String,String> r){integer(r.get("priceTwd"),1,99999999,"priceTwd");}
        public Object apply(Map<String,String> r,String request,String note,CustomUserDetails actor) {
            var s=sku(r);var product=service.adminDetail((String)s.get("product_id"));
            var skus=product.skus().stream().map(k->new CatalogPayloads.Sku(k.id(),k.code(),k.label(),k.id().equals(s.get("id"))?Integer.valueOf(r.get("priceTwd")):k.priceTwd(),k.enabled())).toList();
            var result=service.update(product.id(),new CatalogPayloads.Write(product.title(),product.brand(),product.category(),product.description(),product.version(),skus,product.brandId(),product.categoryId(),product.workId(),null),actor);
            // Catalog's ordinary update has no requestId. The worker commits this result and DONE in that same SQL transaction.
            return Map.of("productId",result.id(),"version",result.version(),"requestId",request,"note",note);
        }
    }
    @Component public static class Supplier extends Base {
        private final PurchasingService service;
        public Supplier(JdbcTemplate db,PurchasingService service){super(db);this.service=service;}
        public String type(){return "SUPPLIER_ITEM";}public String permission(){return "purchasing.items.update";}
        public List<String> headers(){return List.of("supplierCode","skuCode","unitCost","leadDays","enabled");}
        void validate(Map<String,String> r){r.put("supplierCode",code(r.get("supplierCode"),"[A-Za-z0-9_-]{1,32}","supplierCode"));integer(r.get("unitCost"),0,100000000,"unitCost");integer(r.get("leadDays"),0,3650,"leadDays");r.put("enabled",Boolean.toString(bool(r.get("enabled"))));}
        public String key(Map<String,String> r){return r.get("supplierCode")+":"+r.get("skuCode");}
        Map<String,Object> supplier(Map<String,String> r){return one("SELECT id FROM supplier WHERE code=?",r.get("supplierCode"));}
        public void references(Map<String,String> r){super.references(r);supplier(r);}
        private List<Map<String,Object>> item(Map<String,String> r){return db.queryForList("SELECT i.* FROM supplier_item i JOIN supplier s ON s.id=i.supplier_id JOIN catalog_sku k ON k.id=i.sku_id WHERE s.code=? AND k.code=?",r.get("supplierCode"),r.get("skuCode"));}
        public Object current(Map<String,String> r){var rows=item(r);return rows.isEmpty()?Map.of():camel(rows.get(0));}
        public Object apply(Map<String,String> r,String request,String note,CustomUserDetails actor) {
            var s=sku(r);var rows=item(r);var old=rows.isEmpty()?Map.<String,Object>of():rows.get(0);
            return service.item((String)supplier(r).get("id"),new StockPayloads.SupplierItem(request,(int)num(old.get("version")),(String)s.get("id"),old.isEmpty()?r.get("skuCode"):(String)old.get("supplier_sku"),Long.parseLong(r.get("unitCost")),old.isEmpty()?1:(int)num(old.get("moq")),Integer.parseInt(r.get("leadDays"))),bool(r.get("enabled")),note,actor);
        }
    }
    @Component public static class Promotion extends Base {
        private final PromotionService service;
        public Promotion(JdbcTemplate db,PromotionService service){super(db);this.service=service;}
        public String type(){return "PROMOTION_CODE";}public String permission(){return "promotions.codes";}
        public List<String> headers(){return List.of("promotionId","code");}
        void validate(Map<String,String> r) {
            if(!r.get("promotionId").matches(FinancePayloads.UUID))throw fail(400,"promotionId 格式不正確");
            r.put("code",code(r.get("code"),"[A-Za-z0-9][A-Za-z0-9_-]{2,31}","code"));
        }
        public String key(Map<String,String> r){return r.get("code");}
        public void references(Map<String,String> r){one("SELECT id FROM promotion WHERE id=?",r.get("promotionId"));}
        public Object current(Map<String,String> r){var p=one("SELECT id,status,version FROM promotion WHERE id=?",r.get("promotionId"));return Map.of("promotion",camel(p),"existingCode",db.queryForList("SELECT promotion_id,code FROM promotion_code WHERE code=?",r.get("code")));}
        public Object apply(Map<String,String> r,String request,String note,CustomUserDetails actor) {
            var p=one("SELECT version FROM promotion WHERE id=?",r.get("promotionId"));
            return service.addCodes(r.get("promotionId"),new PromotionPayloads.AddCodes(request,(int)num(p.get("version")),List.of(r.get("code"))),actor,note);
        }
    }
}
