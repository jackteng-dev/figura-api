package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.I18nPayloads.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.fail;

/** Human-entered content only. Locks always follow the existing catalog writer order. */
@Service
public class CatalogTranslationService {
    private final JdbcTemplate db;
    private final FinanceSupport support;
    private final CatalogMasterService masters;
    private final boolean enabled;
    public CatalogTranslationService(JdbcTemplate db,FinanceSupport support,CatalogMasterService masters,
            @Value("${shop.i18n.enabled:false}") boolean enabled) {
        this.db=db;this.support=support;this.masters=masters;this.enabled=enabled;
    }
    public boolean enabled() {return enabled;}
    public static String locale(String locale) {return "en".equals(locale)||"ja".equals(locale)?locale:"zh-Hant";}
    public String publicLocale(String value) {return enabled?locale(value):"zh-Hant";}
    static String text(String value,int max) {
        if(value!=null&&value.length()>max)throw fail(400,"譯文過長");
        return value==null||value.isBlank()?null:value.trim();
    }
    private static void writableLocale(String locale) {if(!Set.of("en","ja").contains(locale))throw fail(400,"譯文語系僅限 en 或 ja");}
    public record Translation(String locale,String title,String description,String specNote,String name,int version) {}
    public record Applied(Translation translation,boolean replayed) {}
    public record Localized(Map<String,String> fields,String contentLocale,List<String> translatedFields) {}
    /** Only applicable fields count toward completeness (e.g. a product with no work has no work field). */
    public static Localized fallback(Map<String,String> original,Map<String,String> translated,String requested) {
        String lang=locale(requested);var fields=new LinkedHashMap<String,String>();var used=new ArrayList<String>();boolean complete=true;
        for(var e:original.entrySet()) {
            String value="zh-Hant".equals(lang)?null:translated.get(e.getKey());
            if(value!=null&&!value.isBlank()){fields.put(e.getKey(),value);used.add(e.getKey());}
            else {fields.put(e.getKey(),e.getValue());if(e.getValue()!=null&&!e.getValue().isBlank())complete=false;}
        }
        return new Localized(Collections.unmodifiableMap(fields),!"zh-Hant".equals(lang)&&complete?lang:"zh-Hant",List.copyOf(used));
    }
    private Translation translation(String type,String id,String lang) {
        String table=type.equals("PRODUCT")?"product_translation":"catalog_master_translation",key=type.equals("PRODUCT")?"product_id":"master_id";
        var rows=db.queryForList("SELECT * FROM "+table+" WHERE "+key+"=? AND locale=?",id,lang);
        if(rows.isEmpty())return new Translation(lang,null,null,null,null,0);
        var r=rows.get(0);return new Translation(lang,(String)r.get("title"),(String)r.get("description"),(String)r.get("spec_note"),(String)r.get("name"),((Number)r.get("version")).intValue());
    }
    private String masterTable(String id,boolean lock) {
        for(String table:List.of("catalog_brand","catalog_work","catalog_category"))
            if(!db.queryForList("SELECT id FROM "+table+" WHERE id=?"+(lock?" FOR UPDATE":""),id).isEmpty())return table;
        throw fail(404,"找不到主檔");
    }
    private void target(String type,String id,boolean lock) {
        if(type.equals("MASTER"))masterTable(id,lock);
        else if(db.queryForList("SELECT id FROM catalog_product WHERE id=?"+(lock?" FOR UPDATE":""),id).isEmpty())throw fail(404,"找不到商品");
    }
    @Transactional(readOnly=true) public List<Translation> read(String type,String id) {
        target(type,id,false);return List.of(translation(type,id,"en"),translation(type,id,"ja"));
    }
    public Localized product(String id,String brand,String category,String work,Map<String,String> originals,String requested) {
        String lang=publicLocale(requested);var translated=new LinkedHashMap<String,String>();
        if(!lang.equals("zh-Hant")) {
            var t=translation("PRODUCT",id,lang);translated.put("title",t.title());translated.put("description",t.description());translated.put("specNote",t.specNote());
            translated.put("brand",translation("MASTER",brand,lang).name());translated.put("category",translation("MASTER",category,lang).name());
            if(work!=null)translated.put("work",translation("MASTER",work,lang).name());
        }
        return fallback(originals,translated,lang);
    }
    public Localized title(String id,String title,String requested) {
        String lang=publicLocale(requested);
        return fallback(Map.of("title",title),lang.equals("zh-Hant")?Map.of():nullable("title",translation("PRODUCT",id,lang).title()),lang);
    }
    private static Map<String,String> nullable(String key,String value) {var out=new HashMap<String,String>();out.put(key,value);return out;}
    public String masterName(String id,String original,String requested) {
        return master(id,original,requested).fields().get("name");
    }
    public Localized master(String id,String original,String requested) {
        String lang=publicLocale(requested);
        return fallback(nullable("name",original),lang.equals("zh-Hant")?Map.of():nullable("name",translation("MASTER",id,lang).name()),lang);
    }
    public boolean hasTitle(String id,String lang) {return !locale(lang).equals("zh-Hant")&&translation("PRODUCT",id,lang).title()!=null;}
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied product(String id,String lang,ProductWrite in,CustomUserDetails actor) {
        return save("PRODUCT",id,lang,in.requestId(),in.expectedVersion(),text(in.title(),120),text(in.description(),8000),text(in.specNote(),2000),null,in.expectedSourceSha256(),actor);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied master(String id,String lang,MasterWrite in,CustomUserDetails actor) {
        return save("MASTER",id,lang,in.requestId(),in.expectedVersion(),null,null,null,text(in.name(),100),in.expectedSourceName(),actor);
    }
    private Applied save(String type,String id,String lang,String request,int expected,String title,String description,String specNote,String name,String expectedSource,CustomUserDetails actor) {
        writableLocale(lang);if(expected<0)throw fail(400,"版本不正確");
        support.authorize(actor,type.equals("PRODUCT")?"i18n.write":"i18n.write.masters");masters.lock();target(type,id,true);
        // Absent expectedSource keeps the original fingerprint, so earlier request ids replay unchanged.
        String fp=expectedSource==null?support.hash(type,id,lang,expected,title,description,specNote,name):support.hash(type,id,lang,expected,title,description,specNote,name,"SOURCE",expectedSource);
        var prior=db.queryForList("SELECT actor_id,fingerprint,result_json FROM catalog_translation_event WHERE request_id=?",request);
        if(!prior.isEmpty()) {
            var r=prior.get(0);if(((Number)r.get("actor_id")).intValue()!=actor.getId()||!fp.equals(r.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
            return new Applied(decode((String)r.get("result_json")),true);
        }
        // Both target rows are locked above (masters.lock + target FOR UPDATE), so the Chinese source cannot change before commit.
        if(expectedSource!=null&&!expectedSource.equals(currentSource(type,id)))throw fail(409,"SOURCE_CHANGED");
        var before=translation(type,id,lang);if(before.version()!=expected)throw fail(409,"譯文版本已變更，請重新載入");
        if(expected==Integer.MAX_VALUE)throw fail(409,"版本已達上限");
        if(type.equals("PRODUCT"))db.update("INSERT INTO product_translation(product_id,locale,title,description,spec_note,version,updated_by) VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE title=VALUES(title),description=VALUES(description),spec_note=VALUES(spec_note),version=VALUES(version),updated_by=VALUES(updated_by),updated_at=CURRENT_TIMESTAMP(6)",id,lang,title,description,specNote,expected+1,actor.getId());
        else {
            String column=switch(masterTable(id,false)){case "catalog_brand"->"brand_id";case "catalog_work"->"work_id";default->"category_id";};
            db.update("INSERT INTO catalog_master_translation(master_id,locale,name,version,updated_by,"+column+") VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE name=VALUES(name),version=VALUES(version),updated_by=VALUES(updated_by),updated_at=CURRENT_TIMESTAMP(6)",id,lang,name,expected+1,actor.getId(),id);
        }
        var after=translation(type,id,lang);
        try {append(request,actor.getId(),type,id,lang,expected,fp,after);}
        catch(DuplicateKeyException e) {throw fail(409,"操作編號已用於不同內容");}
        return new Applied(after,false);
    }
    /** Product: SHA-256 of the compact JSON ["title","description","specNote"] (null as ""); master: its exact name. */
    String currentSource(String type,String id){
        if(type.equals("PRODUCT")){
            var r=db.queryForMap("SELECT title,description,spec_note FROM catalog_product WHERE id=?",id);
            try{return ImageDecoder.sha(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(java.util.Arrays.asList(java.util.Objects.toString(r.get("title"),""),java.util.Objects.toString(r.get("description"),""),java.util.Objects.toString(r.get("spec_note"),""))));}
            catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
        }
        return db.queryForObject("SELECT name FROM "+masterTable(id,false)+" WHERE id=?",String.class,id);
    }
    private Translation decode(String value) {
        var r=(Map<?,?>)support.decode(value);return new Translation((String)r.get("locale"),(String)r.get("title"),(String)r.get("description"),(String)r.get("specNote"),(String)r.get("name"),((Number)r.get("version")).intValue());
    }
    // Separate method permits deterministic audit-failure injection in integration tests.
    public void append(String request,int actor,String type,String id,String locale,int before,String fp,Translation after) {
        db.update("INSERT INTO catalog_translation_event(request_id,actor_id,target_type,target_id,locale,product_id,master_id,before_version,after_version,fingerprint,result_json) VALUES(?,?,?,?,?,?,?,?,?,?,?)",request,actor,type,id,locale,type.equals("PRODUCT")?id:null,type.equals("MASTER")?id:null,before,after.version(),fp,support.encode(after));
    }
}
