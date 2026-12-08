package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.CatalogPayloads.PublicView;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** SQL operations for derived indexes. Never holds a transaction while calling a provider. */
@Service
public class AiIndexStore {
    private final JdbcTemplate db;private final CatalogService catalog;private final CatalogMasterService masters;private final ObjectMapper json;private final TransactionTemplate tx;
    public AiIndexStore(JdbcTemplate db,CatalogService catalog,CatalogMasterService masters,ObjectMapper json,PlatformTransactionManager tm) {
        this.db=db;this.catalog=catalog;this.masters=masters;this.json=json;tx=new TransactionTemplate(tm);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    public record Product(String id,String text,String sha) {}
    public static String sha(String text){return ImageDecoder.sha(text.getBytes(StandardCharsets.UTF_8));}
    private Product content(PublicView p) {
        // Fixed field order, only public content; price, stock, timestamps and reviews do not affect vectors.
        try {String text="名稱: "+p.title()+"\n品牌: "+p.brand()+"\n作品: "+Objects.toString(p.work(),"")+"\n分類: "+p.category()+"\n規格: "+json.writeValueAsString(p.specs())+"\n公開說明: "+p.description();return new Product(p.id(),text,sha(text));}
        catch(Exception e){throw new IllegalStateException("Cannot encode public content");}
    }
    public Product product(String id){var p=catalog.publicViews(List.of(id)).get(id);return p==null?null:content(p);}
    private String cursor="";
    /** Bounded per pass: missing vectors first, then a rotating window of 200 published products to catch content or master renames. */
    public synchronized List<Product> pendingProducts(String model) {
        var result=new ArrayList<Product>();
        var missing=db.queryForList("SELECT p.id FROM catalog_product p LEFT JOIN product_embedding e ON e.product_id=p.id AND BINARY e.model=? WHERE p.status='PUBLISHED' AND e.product_id IS NULL ORDER BY p.id LIMIT 64",String.class,model);
        for(var view:catalog.publicViews(missing).values())result.add(content(view));
        if(result.size()>=64)return result;
        var window=db.queryForList("SELECT id FROM catalog_product WHERE status='PUBLISHED' AND id>? ORDER BY id LIMIT 200",String.class,cursor);
        cursor=window.size()<200?"":window.get(window.size()-1);
        if(window.isEmpty())return result;
        var known=new HashMap<String,String>();
        var args=new ArrayList<Object>();args.add(model);args.addAll(window);
        db.query("SELECT product_id,content_sha256 FROM product_embedding WHERE BINARY model=? AND product_id IN ("+String.join(",",Collections.nCopies(window.size(),"?"))+")",(org.springframework.jdbc.core.RowCallbackHandler)r->known.put(r.getString(1),r.getString(2)),args.toArray());
        for(var view:catalog.publicViews(window.stream().filter(known::containsKey).toList()).values()){var p=content(view);if(!p.sha().equals(known.get(p.id())))result.add(p);if(result.size()>=64)break;}
        return result;
    }
    public boolean saveProduct(Product source,String model,float[] vector) {
        byte[] bytes=AiVectors.encode(vector);
        return Boolean.TRUE.equals(tx.execute(s->{masters.lock();
            if(db.queryForList("SELECT id FROM catalog_product WHERE id=? AND status='PUBLISHED' FOR SHARE",source.id()).isEmpty())return false;
            var current=product(source.id());if(current==null||!source.sha().equals(current.sha()))return false;
            db.update("INSERT INTO product_embedding(product_id,model,dim,content_sha256,vector) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE model=VALUES(model),dim=VALUES(dim),content_sha256=VALUES(content_sha256),vector=VALUES(vector),updated_at=CURRENT_TIMESTAMP(6)",source.id(),model,vector.length,source.sha(),bytes);return true;
        }));
    }
    public record Policy(String slug,String title,int revision,String body) {}
    public List<Policy> policies(){return db.query("SELECT slug,published_title,published_revision,published_body FROM site_page WHERE kind='POLICY' AND published_revision>0 ORDER BY slug",(r,n)->new Policy(r.getString(1),r.getString(2),r.getInt(3),r.getString(4)));}
    public record Chunk(String id,String slug,String title,int revision,int ordinal,String text,float[] vector) {}
    public List<Chunk> chunks(String model) {
        return db.query("SELECT c.*,p.published_title FROM ai_knowledge_chunk c JOIN site_page p ON p.slug=c.slug AND p.kind='POLICY' AND p.published_revision=c.revision WHERE BINARY c.model=? ORDER BY c.slug,c.ordinal LIMIT 20000",(r,n)->new Chunk(r.getString("id"),r.getString("slug"),r.getString("published_title"),r.getInt("revision"),r.getInt("ordinal"),r.getString("text"),AiVectors.decode(r.getBytes("vector"))),model);
    }
    public boolean hasChunk(Policy p,int ordinal,String text,String model){return db.queryForObject("SELECT COUNT(*) FROM ai_knowledge_chunk WHERE slug=? AND revision=? AND ordinal=? AND content_sha256=? AND BINARY model=?",Long.class,p.slug(),p.revision(),ordinal,sha(text),model)>0;}
    public void saveChunk(Policy p,int ordinal,String text,String model,float[] vector) {
        tx.executeWithoutResult(s->{
            var rows=db.queryForList("SELECT published_title,published_body,published_revision FROM site_page WHERE slug=? AND kind='POLICY' FOR SHARE",p.slug());
            if(rows.isEmpty())return;var r=rows.get(0);
            if(((Number)r.get("published_revision")).intValue()!=p.revision()||!Objects.equals(p.title(),r.get("published_title"))||!Objects.equals(p.body(),r.get("published_body")))return;
            db.update("INSERT INTO ai_knowledge_chunk(id,slug,revision,ordinal,text,content_sha256,model,vector) VALUES(?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE text=VALUES(text),content_sha256=VALUES(content_sha256),model=VALUES(model),vector=VALUES(vector)",UUID.randomUUID().toString(),p.slug(),p.revision(),ordinal,text,sha(text),model,AiVectors.encode(vector));
        });
    }
    public void cleanChunks(){db.update("DELETE c FROM ai_knowledge_chunk c LEFT JOIN site_page p ON p.slug=c.slug AND p.kind='POLICY' AND p.published_revision=c.revision WHERE p.slug IS NULL");}
    public record Vector(String id,float[] value) {}
    private String stampModel;private Map<String,Object> stamp;private List<Vector> cache=List.of();
    /** Stamp covers count, latest update and the published id set (xor+sum of CRC32), so swapping which products are published reloads the cache. */
    public synchronized List<Vector> vectors(String model) {
        String from=" FROM product_embedding e JOIN catalog_product p ON p.id=e.product_id AND p.status='PUBLISHED' WHERE BINARY e.model=?";
        var next=db.queryForMap("SELECT COUNT(*) n,MAX(e.updated_at) t,BIT_XOR(CRC32(e.product_id)) x,SUM(CRC32(e.product_id)) y"+from,model);
        if(!model.equals(stampModel)||!next.equals(stamp)) {
            var loaded=db.query("SELECT e.product_id,e.dim,e.vector"+from+" ORDER BY e.product_id LIMIT 20000",(r,n)->{var v=AiVectors.decode(r.getBytes(3));if(v.length!=r.getInt(2))throw new IllegalArgumentException("Invalid vector dimension");return new Vector(r.getString(1),v);},model);
            cache=List.copyOf(loaded);stamp=next;stampModel=model;
        }return cache;
    }
    public record Cover(String product,String image,String key) {}
    public List<Cover> pendingCovers(){return db.query("SELECT c.product_id,c.image_id,a.object_key FROM product_image_cover c JOIN product_image_asset a ON a.id=c.image_id JOIN catalog_product p ON p.id=c.product_id AND p.status='PUBLISHED' LEFT JOIN product_image_signature s ON s.image_id=c.image_id AND s.algo_version=? WHERE s.image_id IS NULL ORDER BY c.product_id LIMIT 64",(r,n)->new Cover(r.getString(1),r.getString(2),r.getString(3)),AiImageSignature.VERSION);}
    public void saveCover(Cover c,AiImageSignature signature) {
        tx.executeWithoutResult(s->{
            // Product before cover/FKs, matching image mutation order; never wait for a product while holding its cover.
            if(db.queryForList("SELECT id FROM catalog_product WHERE id=? AND status='PUBLISHED' FOR SHARE",c.product()).isEmpty())return;
            if(db.queryForList("SELECT image_id FROM product_image_cover WHERE product_id=? AND image_id=? FOR SHARE",c.product(),c.image()).isEmpty())return;
            db.update("INSERT INTO product_image_signature(image_id,product_id,algo_version,dhash,histogram) SELECT image_id,product_id,?,?,? FROM product_image_cover WHERE product_id=? AND image_id=? ON DUPLICATE KEY UPDATE algo_version=VALUES(algo_version),dhash=VALUES(dhash),histogram=VALUES(histogram)",AiImageSignature.VERSION,signature.dhash(),signature.bytes(),c.product(),c.image());
        });
    }
    public record Image(String product,String image,AiImageSignature signature) {}
    public List<Image> images(){return db.query("SELECT s.* FROM product_image_signature s JOIN product_image_cover c ON c.product_id=s.product_id AND c.image_id=s.image_id JOIN catalog_product p ON p.id=s.product_id AND p.status='PUBLISHED' WHERE s.algo_version=? ORDER BY s.product_id LIMIT 20000",(r,n)->new Image(r.getString("product_id"),r.getString("image_id"),AiImageSignature.decode(r.getLong("dhash"),r.getBytes("histogram"))),AiImageSignature.VERSION);}
    public long publishedCount(){return db.queryForObject("SELECT COUNT(*) FROM catalog_product WHERE status='PUBLISHED'",Long.class);}
    public record Coverage(long indexed,long published) {}
    private Coverage coverage;private String coverageModel;private long coverageAt;
    /** Indexed published products under exactly this key vs all published products; cached 30 s (searches are frequent, counts change slowly). */
    public synchronized Coverage coverage(String model){
        long now=System.nanoTime();
        if(coverage==null||!model.equals(coverageModel)||now-coverageAt>30_000_000_000L){
            coverage=new Coverage(db.queryForObject("SELECT COUNT(*) FROM product_embedding e JOIN catalog_product p ON p.id=e.product_id AND p.status='PUBLISHED' WHERE BINARY e.model=?",Long.class,model),publishedCount());
            coverageModel=model;coverageAt=now;
        }
        return coverage;
    }
    public Map<String,Long> counts(String model){return Map.of("productEmbeddings",db.queryForObject("SELECT COUNT(*) FROM product_embedding e JOIN catalog_product p ON p.id=e.product_id AND p.status='PUBLISHED' WHERE BINARY e.model=?",Long.class,model),"policyChunks",db.queryForObject("SELECT COUNT(*) FROM ai_knowledge_chunk c JOIN site_page p ON p.slug=c.slug AND p.kind='POLICY' AND p.published_revision=c.revision WHERE BINARY c.model=?",Long.class,model),"imageSignatures",db.queryForObject("SELECT COUNT(*) FROM product_image_signature s JOIN product_image_cover c ON c.image_id=s.image_id AND c.product_id=s.product_id JOIN catalog_product p ON p.id=s.product_id AND p.status='PUBLISHED' WHERE s.algo_version=?",Long.class,AiImageSignature.VERSION));}
}
