package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.ModelPayloads.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository
public class ProductModelStore {
    public record Asset(View view,String objectKey,String sha256) {}
    private final JdbcTemplate db;
    public ProductModelStore(JdbcTemplate db){this.db=db;}
    private final RowMapper<Asset> assets=(r,n)->new Asset(new View(r.getString("id"),r.getString("product_id"),r.getInt("version_no"),r.getInt("version"),r.getString("status"),r.getInt("size_bytes"),r.getInt("triangle_count"),r.getInt("vertex_count"),r.getInt("image_count"),Source.valueOf(r.getString("source_type")),r.getString("license_name"),r.getString("license_url"),r.getString("attribution"),r.getBoolean("ai_generated"),r.getBoolean("real_scale"),r.getBoolean("ar_enabled"),r.getObject("rights_confirmed_by",Integer.class),r.getObject("rights_confirmed_at",java.time.LocalDateTime.class),r.getString("note"),r.getInt("created_by"),r.getObject("created_at",java.time.LocalDateTime.class),r.getObject("updated_at",java.time.LocalDateTime.class)),r.getString("object_key"),r.getString("sha256"));
    private final RowMapper<Event> events=(r,n)->new Event(r.getString("request_id"),r.getInt("actor_id"),r.getString("actor_username"),r.getString("product_id"),r.getString("model_id"),r.getString("action"),r.getInt("before_version"),r.getInt("after_version"),r.getString("fingerprint"),r.getString("note"),r.getString("retired_model_id"),r.getObject("retired_before_version",Integer.class),r.getObject("retired_after_version",Integer.class),r.getObject("created_at",java.time.LocalDateTime.class));
    public List<Asset> list(String product,boolean lock){return db.query("SELECT * FROM product_model_asset WHERE product_id=? ORDER BY id"+(lock?" FOR UPDATE":""),assets,product);}
    public Asset find(String id){return db.query("SELECT * FROM product_model_asset WHERE id=?",assets,id).stream().findFirst().orElse(null);}
    public Asset active(String product){return db.query("SELECT a.* FROM product_model_asset a JOIN catalog_product p ON p.id=a.product_id WHERE a.product_id=? AND a.status='ACTIVE' AND p.status='PUBLISHED'",assets,product).stream().findFirst().orElse(null);}
    public Event request(String request){return db.query("SELECT * FROM product_model_event WHERE request_id=?",events,request).stream().findFirst().orElse(null);}
    public void insert(String id,String product,int no,String key,String sha,int size,GlbValidator.Counts counts,Upload meta,int actor){db.update("INSERT INTO product_model_asset(id,product_id,version_no,object_key,sha256,size_bytes,triangle_count,vertex_count,image_count,source_type,license_name,license_url,attribution,ai_generated,note,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",id,product,no,key,sha,size,counts.triangles(),counts.vertices(),counts.images(),meta.sourceType().name(),meta.licenseName(),meta.licenseUrl(),meta.attribution(),meta.aiGenerated(),meta.note(),actor);}
    public int patch(String id,Patch meta,int actor){return db.update("UPDATE product_model_asset SET source_type=?,license_name=?,license_url=?,attribution=?,ai_generated=?,real_scale=?,ar_enabled=?,rights_confirmed_by=?,rights_confirmed_at=IF(?,CURRENT_TIMESTAMP(6),NULL),note=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=? AND version=? AND status='DRAFT'",meta.sourceType().name(),meta.licenseName(),meta.licenseUrl(),meta.attribution(),meta.aiGenerated(),meta.realScale(),meta.arEnabled(),meta.rightsConfirmed()?actor:null,meta.rightsConfirmed(),meta.note(),id,meta.expectedVersion());}
    public int state(View model,String status){return db.update("UPDATE product_model_asset SET status=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=? AND version=?",status,model.id(),model.version());}
    public void append(Event e){db.update("INSERT INTO product_model_event(request_id,actor_id,actor_username,product_id,model_id,action,before_version,after_version,fingerprint,note,retired_model_id,retired_before_version,retired_after_version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",e.requestId(),e.actorId(),e.actorUsername(),e.productId(),e.modelId(),e.action(),e.beforeVersion(),e.afterVersion(),e.fingerprint(),e.note(),e.retiredModelId(),e.retiredBeforeVersion(),e.retiredAfterVersion());}
    public void queue(String key){db.update("INSERT INTO product_model_cleanup(object_key) VALUES(?) ON DUPLICATE KEY UPDATE object_key=object_key",key);}
    public String lockQueue(String key){return db.query("SELECT object_key FROM product_model_cleanup WHERE object_key=? FOR UPDATE",(r,n)->r.getString(1),key).stream().findFirst().orElse(null);}
    public String nextCleanup(){return db.query("SELECT object_key FROM product_model_cleanup WHERE not_before<=CURRENT_TIMESTAMP(6) ORDER BY not_before,object_key LIMIT 1 FOR UPDATE SKIP LOCKED",(r,n)->r.getString(1)).stream().findFirst().orElse(null);}
    public int referenced(String key){return db.queryForObject("SELECT COUNT(*) FROM product_model_asset WHERE object_key=? AND status<>'DELETED'",Integer.class,key);}
    public void unqueue(String key){db.update("DELETE FROM product_model_cleanup WHERE object_key=?",key);}
    public void retry(String key){db.update("UPDATE product_model_cleanup SET attempts=attempts+1,not_before=CURRENT_TIMESTAMP(6)+INTERVAL 5 MINUTE WHERE object_key=?",key);}
}
