package dev.jackteng.figura.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.CheckoutPayloads;
import dev.jackteng.figura.dto.CustomerPayloads;
import dev.jackteng.figura.dto.I18nPayloads;
import dev.jackteng.figura.dto.ImportPayloads;
import dev.jackteng.figura.dto.ModelPayloads;
import dev.jackteng.figura.dto.ShoppingPayloads;
import dev.jackteng.figura.dto.StockPayloads;
import dev.jackteng.figura.mapper.CustomerMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

/**
 * Commerce V3 closeout (item H): the remaining sandbox demo data, created by Seeder v3 only.
 * <ul>
 * <li>Every write goes through the normal service (validation, versions, audits) as the seeder's system account.</li>
 * <li>Each part is controlled by its own feature flag; a part whose flag is off is reported in {@code skipped}.</li>
 * <li>Idempotent: existing demo data is found by fixed names, codes, creator or deterministic request ids first,
 *     and the reported numbers are read back from the database, so a rerun reports the same summary.</li>
 * <li>A part the services do not allow is reported in {@code unsupported}; it is never forced with SQL.</li>
 * <li>Demo 3D model (item G follow-up): the self-made CC0 figure from {@code tools/models} on one published demo product.</li>
 * </ul>
 */
@Component
public class SandboxSeederV3Demo {
    static final String TRANSLATIONS = "/sandbox-i18n/demo-catalog-translations.json";
    static final String RISK_MESSAGE = "訂單審核中，通過後即可付款";
    static final String WAREHOUSE_CODE = "SANDBOX-B", WAREHOUSE_NAME = "沙盒示範第二倉（虛構）", TRANSFER_NOTE = "沙盒示範：分倉調撥（虛構）";
    static final int SPLIT_SKUS = 3, SPLIT_QTY = 2;
    static final String IMPORT_FILE = "sandbox-demo-import.csv", IMPORT_NOTE = "沙盒示範匯入（虛構補貨）";
    static final String PRIVACY_EMAIL = "sandbox-privacy-demo@example.test", PRIVACY_PHONE = "0900000777",
            PRIVACY_REASON = "沙盒示範：虛構帳號的刪除申請";
    /** Packaged from tools/models by pom resources (same bytes as the reviewed file, not copied into src/main/resources). */
    static final String MODEL_RESOURCE = "/sandbox-models/figura-demo-figure.glb";
    static final String MODEL_LICENSE = "CC0-1.0", MODEL_LICENSE_URL = "https://creativecommons.org/publicdomain/zero/1.0/",
            MODEL_NOTE = "沙盒示範：自製 CC0 示範公仔模型（tools/models/make_demo_glb.py 程式產生，高 18.2 cm 為設計值，不是商品實體掃描或量測）";
    /** R1–R3 of PRODUCTION_ENABLEMENT_PLAN §5, all REVIEW. */
    static final Map<String, Map<String, Object>> RISK_RULES = rules();
    private static Map<String, Map<String, Object>> rules() {
        var m = new LinkedHashMap<String, Map<String, Object>>();
        m.put("ORDER_VELOCITY", ordered("maxOrders", 5, "windowMinutes", 60));
        m.put("NEW_ACCOUNT_HIGH_VALUE", ordered("accountAgeDays", 3, "minTotalTwd", 20000));
        m.put("SHARED_ADDRESS", ordered("maxCustomers", 3, "windowDays", 30));
        return Collections.unmodifiableMap(m);
    }
    private static Map<String, Object> ordered(String k1, int v1, String k2, int v2) {
        var m = new LinkedHashMap<String, Object>(); m.put(k1, v1); m.put(k2, v2); return Collections.unmodifiableMap(m);
    }

    /**
     * Fixed identities of the demo data. {@link #SANDBOX} is the only production value; tests use unique values so they
     * touch only their own fixtures in a shared database. {@code skuPrefix} limits every stock-changing part to seed SKUs.
     */
    public record Names(String warehouseCode, String importFile, String privacyEmail, String privacyPhone, String riskMessage, String skuPrefix) {
        public static final Names SANDBOX = new Names(WAREHOUSE_CODE, IMPORT_FILE, PRIVACY_EMAIL, PRIVACY_PHONE, RISK_MESSAGE, "FIGURA-AI-");
    }

    public record Translations(int products, int masters, List<String> unmatched) {}
    /**
     * {@code rules}: demo rules that exist (all REVIEW); {@code enabledRules}: of those, enabled;
     * {@code disabledTypes}: demo rule types currently disabled (R1 is created disabled in the sandbox).
     */
    public record RiskRules(int rules, int enabledRules, List<String> disabledTypes, int openEvents) {}
    /**
     * Created disabled: sandbox visitors share one built-in member, so a per-member order-velocity rule would hold
     * ordinary visitor orders for review during busy hours. Staff can enable it in the admin to demonstrate it.
     */
    static final Set<String> CREATED_DISABLED = Set.of("ORDER_VELOCITY");
    public record Stock(int sellableWarehouses, int splitSkus) {}
    public record Imports(int completed) {}
    public record Privacy(int pendingDeletions, int consentGranted) {}
    /** {@code active}: active demo models created by the seeder on the demo product (0 or 1); {@code arEnabled}: that model allows AR. */
    public record Models(int active, boolean arEnabled) {}
    /** Parts the flags allow; null means skipped. */
    public record Result(Translations translations, RiskRules riskRules, Stock stock, Imports imports, Privacy privacy,
                         List<String> skipped, List<String> unsupported, Models models) {
        public Result(Translations translations, RiskRules riskRules, Stock stock, Imports imports, Privacy privacy,
                      List<String> skipped, List<String> unsupported) {
            this(translations, riskRules, stock, imports, privacy, skipped, unsupported, null);
        }
    }

    private final JdbcTemplate db; private final ObjectMapper json;
    private final CatalogTranslationService translations; private final RiskService risk; private final StockInventoryService stock;
    private final ImportService imports; private final ImportWorker importWorker; private final PrivacyService privacy;
    private final CustomerRegistrationService registration; private final CustomerMapper customers;
    private final ShoppingService shopping; private final CheckoutService checkout; private final TransactionTemplate tx;
    private final ProductModelService models;
    private final boolean stockEnabled, importsEnabled, reviewsEnabled, modelsEnabled;
    private final SecureRandom random = new SecureRandom();
    private final Names names;

    @org.springframework.beans.factory.annotation.Autowired
    public SandboxSeederV3Demo(JdbcTemplate db, ObjectMapper json, CatalogTranslationService translations, RiskService risk,
                               StockInventoryService stock, ImportService imports, ImportWorker importWorker, PrivacyService privacy,
                               CustomerRegistrationService registration, CustomerMapper customers, ShoppingService shopping, CheckoutService checkout,
                               PlatformTransactionManager tm, ProductModelService models,
                               @Value("${shop.stock.enabled:false}") boolean stockEnabled,
                               @Value("${shop.imports.enabled:false}") boolean importsEnabled,
                               @Value("${shop.reviews.enabled:false}") boolean reviewsEnabled,
                               @Value("${shop.models.enabled:false}") boolean modelsPublic,
                               @Value("${shop.models.write-enabled:false}") boolean modelsWritable) {
        this.db = db; this.json = json; this.translations = translations; this.risk = risk; this.stock = stock;
        this.imports = imports; this.importWorker = importWorker; this.privacy = privacy; this.registration = registration;
        this.customers = customers; this.shopping = shopping; this.checkout = checkout;
        this.tx = new TransactionTemplate(tm); this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.models = models;
        this.stockEnabled = stockEnabled; this.importsEnabled = importsEnabled; this.reviewsEnabled = reviewsEnabled;
        // Both: an uploaded model that the public catalog never shows would only be a hidden demo.
        this.modelsEnabled = modelsPublic && modelsWritable;
        this.names = Names.SANDBOX;
    }
    /** Same services and flags with other demo identities (integration tests). */
    public SandboxSeederV3Demo withNames(Names names) { return new SandboxSeederV3Demo(this, names); }
    private SandboxSeederV3Demo(SandboxSeederV3Demo o, Names names) {
        this.db = o.db; this.json = o.json; this.translations = o.translations; this.risk = o.risk; this.stock = o.stock;
        this.imports = o.imports; this.importWorker = o.importWorker; this.privacy = o.privacy; this.registration = o.registration;
        this.customers = o.customers; this.shopping = o.shopping; this.checkout = o.checkout; this.tx = o.tx; this.models = o.models;
        this.stockEnabled = o.stockEnabled; this.importsEnabled = o.importsEnabled; this.reviewsEnabled = o.reviewsEnabled;
        this.modelsEnabled = o.modelsEnabled;
        this.names = names;
    }

    static String uuid(String key) { return SandboxSeederV3.uuid("demo|" + key); }

    /**
     * @param demoCustomers all demo members (consent check)
     * @param sampleCustomers fictional sample buyers (not the shared built-in member); the risk demo order uses the first
     */
    public Result populate(CustomUserDetails actor, Collection<String> demoCustomers, List<String> sampleCustomers) {
        var skipped = new ArrayList<String>(); var unsupported = new ArrayList<String>();
        Translations t = null; RiskRules r = null; Stock s = null; Imports i = null; Privacy p = null; Models m = null;
        if (translations.enabled()) t = translations(translationFile(), actor); else skipped.add("translations: shop.i18n.enabled=false");
        if (modelsEnabled) m = models(modelFile(), actor, unsupported); else skipped.add("models: shop.models.enabled 或 shop.models.write-enabled 為 false");
        if (stockEnabled) s = stock(actor, unsupported); else skipped.add("stock: shop.stock.enabled=false");
        if (importsEnabled) i = imports(actor); else skipped.add("imports: shop.imports.enabled=false");
        if (privacy.enabled()) p = privacy(demoCustomers, unsupported); else skipped.add("privacy: shop.privacy.enabled=false");
        // Reviews: ReviewService rejects AI_CONCEPT products by design, and every sandbox product is one.
        if (!reviewsEnabled) skipped.add("reviews: shop.reviews.enabled=false");
        else unsupported.add("reviews: 沙盒商品皆為 AI 概念展示商品，評價服務依設計不開放（概念展示商品不開放評價）；不以 SQL 旁路建立");
        // Last: the demo order must be placed after the rules exist and must not reserve stock that the parts above use.
        if (risk.enabled()) r = risk(actor, sampleCustomers, unsupported); else skipped.add("riskRules: shop.risk.enabled=false");
        return new Result(t, r, s, i, p, List.copyOf(skipped), List.copyOf(unsupported), m);
    }

    // ---------------------------------------------------------------- demo 3D model
    public static byte[] modelFile() {
        try (var in = SandboxSeederV3Demo.class.getResourceAsStream(MODEL_RESOURCE)) {
            if (in == null) throw new IllegalStateException("缺少沙盒示範模型資源 " + MODEL_RESOURCE);
            return in.readAllBytes();
        } catch (IOException e) { throw new IllegalStateException("無法讀取沙盒示範模型資源", e); }
    }
    /**
     * Uploads, confirms and activates the demo model on the published demo product with the lowest seed SKU code,
     * through {@link ProductModelService} (GLB validation, versions, audit). Request ids are derived from the product
     * and the file's SHA-256, so a rerun replays every step and writes nothing; a model that staff later retired is
     * not activated again. A product that already has a model not uploaded by the seeder is left alone.
     */
    public Models models(byte[] glb, CustomUserDetails actor, List<String> unsupported) {
        String prefix = names.skuPrefix();
        var target = db.queryForList("SELECT p.id FROM catalog_sku s JOIN catalog_product p ON p.id=s.product_id WHERE LEFT(s.code,?)=? "
                + "AND p.status='PUBLISHED' AND p.content_origin='AI_CONCEPT' ORDER BY s.code LIMIT 1", String.class, prefix.length(), prefix);
        if (target.isEmpty()) { unsupported.add("models: 找不到已上架的示範商品；不建立示範模型"); return new Models(0, false); }
        String product = target.get(0);
        String takeOver = "models: 示範商品已有其他員工上傳的模型；不接手";
        if (foreignModels(product, actor) > 0) { unsupported.add(takeOver); return readModels(product, actor); }
        String sha = ImageDecoder.sha(glb), key = "model|" + product + "|" + sha;
        var source = ModelPayloads.Source.SELF_MADE;
        var uploaded = models.upload(product, new ModelPayloads.Upload(uuid(key + "|upload"), source, MODEL_LICENSE, MODEL_LICENSE_URL, null,
                false, MODEL_NOTE), new BytesFile(glb), actor);
        String model = uploaded.event().modelId();
        // Versions come from each step's own event, which a replay returns unchanged.
        var patched = models.patch(product, model, new ModelPayloads.Patch(uuid(key + "|patch"), uploaded.event().afterVersion(), source,
                MODEL_LICENSE, MODEL_LICENSE_URL, null, false, true, true, true, MODEL_NOTE), actor);
        var activate = new ModelPayloads.Command(uuid(key + "|activate"), patched.event().afterVersion());
        try {
            // One transaction: the service takes its usual locks (staff → master guard → product), then the ownership
            // check is repeated under the product lock, so a model staff added after the first check is never retired.
            tx.executeWithoutResult(status -> {
                models.command(product, model, "ACTIVATE", activate, actor);
                if (foreignModels(product, actor) > 0) throw new ForeignModel();
            });
        } catch (ForeignModel e) { unsupported.add(takeOver); }
        return readModels(product, actor);
    }
    private static final class ForeignModel extends RuntimeException { ForeignModel() { super(null, null, false, false); } }
    private int foreignModels(String product, CustomUserDetails actor) {
        return db.queryForObject("SELECT COUNT(*) FROM product_model_asset WHERE product_id=? AND status<>'DELETED' AND created_by<>?",
                Integer.class, product, actor.getId());
    }
    private Models readModels(String product, CustomUserDetails actor) {
        var rows = db.queryForList("SELECT ar_enabled FROM product_model_asset WHERE product_id=? AND status='ACTIVE' AND created_by=?",
                Boolean.class, product, actor.getId());
        return new Models(rows.size(), !rows.isEmpty() && Boolean.TRUE.equals(rows.get(0)));
    }
    /** The service reads the upload as a {@link org.springframework.web.multipart.MultipartFile}; only these bytes are offered. */
    private record BytesFile(byte[] bytes) implements org.springframework.web.multipart.MultipartFile {
        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return "figura-demo-figure.glb"; }
        @Override public String getContentType() { return "model/gltf-binary"; }
        @Override public boolean isEmpty() { return bytes.length == 0; }
        @Override public long getSize() { return bytes.length; }
        @Override public byte[] getBytes() { return bytes.clone(); }
        @Override public java.io.InputStream getInputStream() { return new java.io.ByteArrayInputStream(bytes); }
        @Override public void transferTo(java.io.File dest) { throw new UnsupportedOperationException(); }
    }

    // ---------------------------------------------------------------- translations
    private static String text(JsonNode node, String field) {
        var v = node.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText().trim();
    }
    public JsonNode translationFile() {
        try (var in = SandboxSeederV3Demo.class.getResourceAsStream(TRANSLATIONS)) {
            if (in == null) throw new IllegalStateException("缺少沙盒譯文資源 " + TRANSLATIONS);
            var file = json.readTree(in);
            if (!"figura-catalog-i18n/1".equals(file.path("schema").asText())) throw new IllegalStateException("沙盒譯文資源格式不正確");
            return file;
        } catch (IOException e) { throw new IllegalStateException("無法讀取沙盒譯文資源", e); }
    }
    /** Writes missing en/ja translations for exactly matching products and masters; never overwrites an existing one. */
    public Translations translations(JsonNode file, CustomUserDetails actor) {
        var unmatched = new ArrayList<String>();
        var productIds = new ArrayList<String>(); var masterIds = new ArrayList<String>();
        for (var p : file.path("products")) {
            String title = p.path("sourceTitle").asText(), sha = p.path("sourceSha").asText();
            var ids = db.queryForList("SELECT id FROM catalog_product WHERE title=? AND content_origin='AI_CONCEPT'", String.class, title)
                    .stream().filter(id -> title.equals(db.queryForObject("SELECT title FROM catalog_product WHERE id=?", String.class, id))).toList();
            if (ids.size() != 1) { unmatched.add("PRODUCT " + title); continue; }
            String id = ids.get(0); boolean ok = true;
            for (String lang : List.of("en", "ja")) {
                var node = p.path(lang);
                if (!saveProduct(id, lang, sha, text(node, "title"), text(node, "description"), text(node, "specNote"), actor)) { ok = false; break; }
            }
            if (ok) productIds.add(id); else unmatched.add("PRODUCT " + title + "（中文原文已變更）");
        }
        for (var m : file.path("masters")) {
            String kind = m.path("kind").asText(), name = m.path("sourceName").asText();
            String table = switch (kind) { case "BRAND" -> "catalog_brand"; case "WORK" -> "catalog_work"; case "CATEGORY" -> "catalog_category"; default -> null; };
            if (table == null) { unmatched.add(kind + " " + name); continue; }
            // Collation is case/accent-insensitive; only an exact name is the source the translation was made from.
            var ids = db.queryForList("SELECT id,name FROM " + table + " WHERE name=?", name).stream()
                    .filter(row -> name.equals(row.get("name"))).map(row -> (String) row.get("id")).toList();
            if (ids.size() != 1) { unmatched.add(kind + " " + name); continue; }
            String id = ids.get(0); boolean ok = true;
            for (String lang : List.of("en", "ja"))
                if (!saveMaster(id, lang, name, text(m.path(lang), "name"), actor)) { ok = false; break; }
            if (ok) masterIds.add(id); else unmatched.add(kind + " " + name + "（中文名稱已變更）");
        }
        return new Translations(rows("product_translation", "product_id", productIds), rows("catalog_master_translation", "master_id", masterIds), List.copyOf(unmatched));
    }
    private int rows(String table, String key, List<String> ids) {
        if (ids.isEmpty()) return 0;
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        return db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE locale IN ('en','ja') AND " + key + " IN (" + in + ")", Integer.class, ids.toArray());
    }
    /** Writes only a missing translation; an existing one (possibly edited by staff) is never overwritten. False when the source changed. */
    private boolean saveProduct(String id, String lang, String sha, String title, String description, String specNote, CustomUserDetails actor) {
        var current = translations.read("PRODUCT", id).stream().filter(x -> x.locale().equals(lang)).findFirst().orElseThrow();
        if (current.version() > 0) return true;
        try {
            translations.product(id, lang, new I18nPayloads.ProductWrite(uuid("i18n|PRODUCT|" + id + "|" + lang + "|" + sha), 0, title, description, specNote, sha), actor);
            return true;
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() == 409 && "SOURCE_CHANGED".equals(e.getReason())) return false;
            throw e;
        }
    }
    private boolean saveMaster(String id, String lang, String source, String name, CustomUserDetails actor) {
        var current = translations.read("MASTER", id).stream().filter(x -> x.locale().equals(lang)).findFirst().orElseThrow();
        if (current.version() > 0) return true;
        try {
            translations.master(id, lang, new I18nPayloads.MasterWrite(uuid("i18n|MASTER|" + id + "|" + lang + "|" + source), 0, name, source), actor);
            return true;
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() == 409 && "SOURCE_CHANGED".equals(e.getReason())) return false;
            throw e;
        }
    }

    // ---------------------------------------------------------------- risk rules + one OPEN event
    public RiskRules risk(CustomUserDetails actor, List<String> sampleCustomers, List<String> unsupported) {
        for (var e : RISK_RULES.entrySet()) {
            if (!db.queryForList("SELECT id FROM risk_rule WHERE type=? AND created_by=? AND public_message=?", e.getKey(), actor.getId(), names.riskMessage()).isEmpty()) continue;
            risk.create(new RiskService.RuleWrite(uuid("risk-rule|" + e.getKey() + "|" + names.riskMessage()), null, e.getKey(), e.getValue(), "REVIEW", names.riskMessage(), !CREATED_DISABLED.contains(e.getKey())), actor);
        }
        if (sampleCustomers.isEmpty()) unsupported.add("riskRules: seed 沒有虛構示範買家，未建立示範風險事件");
        else riskOrder(sampleCustomers, unsupported);
        int rules = db.queryForObject("SELECT COUNT(*) FROM risk_rule WHERE created_by=? AND public_message=? AND action='REVIEW'", Integer.class, actor.getId(), names.riskMessage());
        int enabled = db.queryForObject("SELECT COUNT(*) FROM risk_rule WHERE created_by=? AND public_message=? AND action='REVIEW' AND enabled=TRUE", Integer.class, actor.getId(), names.riskMessage());
        var disabled = db.queryForList("SELECT type FROM risk_rule WHERE created_by=? AND public_message=? AND action='REVIEW' AND enabled=FALSE ORDER BY type", String.class, actor.getId(), names.riskMessage());
        int open = db.queryForObject("SELECT COUNT(*) FROM risk_event e JOIN risk_rule r ON r.id=e.rule_id WHERE r.created_by=? AND r.public_message=? AND e.status='OPEN'", Integer.class, actor.getId(), names.riskMessage());
        if (open == 0) unsupported.add("riskRules: 目前沒有 OPEN 的示範風險事件（可能已被審核，或示範買家不符合 R2 條件）");
        return new RiskRules(rules, enabled, List.copyOf(disabled), open);
    }
    /**
     * One pending order that NEW_ACCOUNT_HIGH_VALUE (≥ NT$20,000, account < 3 days) puts on review, so the shared admin
     * account has an OPEN event to approve or reject. Placed through the normal cart → order path once (fixed request id).
     */
    private void riskOrder(List<String> sampleCustomers, List<String> unsupported) {
        // Already placed for any sample buyer: never place a second one.
        for (String c : sampleCustomers)
            if (!db.queryForList("SELECT id FROM checkout_group WHERE customer_id=? AND request_id=?", c, uuid("risk-order|" + c)).isEmpty()) return;
        int days = ((Number) RISK_RULES.get("NEW_ACCOUNT_HIGH_VALUE").get("accountAgeDays")).intValue();
        // R2 only matches a young account; keep a one-hour margin so the check and the placement agree.
        String customer = sampleCustomers.stream().filter(c -> Boolean.TRUE.equals(db.queryForObject(
                "SELECT created_at>=CURRENT_TIMESTAMP(6)-INTERVAL " + days + " DAY+INTERVAL 1 HOUR FROM customer WHERE id=?", Boolean.class, c))).findFirst().orElse(null);
        if (customer == null) { unsupported.add("riskRules: 示範買家註冊已超過 " + days + " 天，R2 不會命中；請使用新的空沙盒 DB"); return; }
        String request = uuid("risk-order|" + customer);
        long min = ((Number) RISK_RULES.get("NEW_ACCOUNT_HIGH_VALUE").get("minTotalTwd")).longValue();
        var skus = db.queryForList("""
                SELECT k.id,k.price_twd FROM catalog_sku k JOIN catalog_product p ON p.id=k.product_id JOIN sku_inventory i ON i.sku_id=k.id
                 WHERE p.status='PUBLISHED' AND p.content_origin='AI_CONCEPT' AND k.enabled=TRUE AND k.price_twd>0
                   AND i.quantity-i.reserved >= CEIL(?/k.price_twd)+1 AND k.code LIKE CONCAT(?,'%')
                 ORDER BY k.price_twd DESC,k.code LIMIT 1""", min, names.skuPrefix());
        if (skus.isEmpty()) { unsupported.add("riskRules: 找不到庫存足夠的示範商品，未建立示範風險事件"); return; }
        String sku = (String) skus.get(0).get("id"); int qty = (int) Math.ceil((double) min / ((Number) skus.get(0).get("price_twd")).intValue());
        String address = SandboxSeeder.addressId(customer);
        var existing = db.queryForList("SELECT version,deleted FROM customer_address WHERE id=? AND customer_id=?", address, customer);
        int addressVersion;
        if (existing.isEmpty())
            addressVersion = shopping.saveAddress(customer, address, new ShoppingPayloads.AddressWrite(0, "虛構收件人", "0900000000", "100", "範例市", "展示區", "沙盒路 1 號")).version();
        else if (truthy(existing.get(0).get("deleted"))) {
            unsupported.add("riskRules: 示範買家的地址已被刪除，未建立示範風險事件"); return;
        } else addressVersion = ((Number) existing.get(0).get("version")).intValue();
        for (var line : shopping.cart(customer).items())
            if (!line.skuId().equals(sku)) shopping.removeItem(customer, line.skuId(), shopping.cart(customer).version());
        shopping.setItem(customer, sku, new ShoppingPayloads.CartWrite(shopping.cart(customer).version(), qty));
        var cart = shopping.cart(customer);
        if (cart.items().size() != 1 || cart.items().get(0).quantity() != qty) throw new IllegalStateException("示範風險訂單的購物車內容不正確，未下單");
        // Unified checkout (works with shop.checkout.legacy-direct.enabled=false); the stock child order is risk-evaluated.
        var quote = checkout.quote(customer);
        checkout.place(customer, new CheckoutPayloads.Place(request, cart.version(), address, addressVersion, quote.totalTwd(),
                null, null, null, null, null, null, null, null, null, null));
    }

    // ---------------------------------------------------------------- multi-warehouse stock
    public Stock stock(CustomUserDetails actor, List<String> unsupported) {
        String code = names.warehouseCode();
        if (db.queryForList("SELECT id FROM stock_warehouse WHERE code=?", code).isEmpty())
            stock.warehouse(null, new StockPayloads.Warehouse(uuid("stock-warehouse|" + code), 0, code, WAREHOUSE_NAME, "SELLABLE", true), actor);
        var row = db.queryForMap("SELECT id,enabled FROM stock_warehouse WHERE code=?", code);
        String second = (String) row.get("id");
        // A warehouse staff disabled on purpose is never revived.
        if (!truthy(row.get("enabled"))) { unsupported.add("stock: 示範第二倉已被停用，不重新啟用"); return new Stock(sellable(), split(second)); }
        var mains = db.queryForList("SELECT id FROM stock_warehouse WHERE code='MAIN'", String.class);
        // Same deterministic id StockLedger uses when it creates MAIN during the first initialization.
        String main = mains.isEmpty() ? UUID.nameUUIDFromBytes("figura-stock-warehouse:MAIN".getBytes(StandardCharsets.UTF_8)).toString() : mains.get(0);
        int split = split(second);
        if (split < SPLIT_SKUS) {
            var candidates = db.queryForList("""
                    SELECT k.id,i.version FROM catalog_sku k JOIN catalog_product p ON p.id=k.product_id JOIN sku_inventory i ON i.sku_id=k.id
                     WHERE p.status='PUBLISHED' AND p.content_origin='AI_CONCEPT' AND k.enabled=TRUE AND i.reserved=0 AND i.quantity>=?
                       AND k.code LIKE CONCAT(?,'%')
                       AND NOT EXISTS(SELECT 1 FROM stock_balance b WHERE b.sku_id=k.id AND b.warehouse_id=? AND b.on_hand<>0)
                     ORDER BY k.code LIMIT ?""", SPLIT_QTY * 3, names.skuPrefix(), second, SPLIT_SKUS - split);
            for (var c : candidates) {
                String sku = (String) c.get("id");
                stock.move("transfers", new StockPayloads.Move(uuid("stock-transfer|" + sku), sku, ((Number) c.get("version")).intValue(),
                        new StockPayloads.Position(main, null), new StockPayloads.Position(second, null), SPLIT_QTY, TRANSFER_NOTE), actor);
            }
        }
        return new Stock(sellable(), split(second));   // read after the transfers, which may create MAIN
    }
    private int sellable() { return db.queryForObject("SELECT COUNT(*) FROM stock_warehouse WHERE type='SELLABLE' AND enabled=TRUE", Integer.class); }
    private int split(String warehouse) {
        return db.queryForObject("SELECT COUNT(DISTINCT sku_id) FROM stock_balance WHERE warehouse_id=? AND on_hand>0", Integer.class, warehouse);
    }

    // ---------------------------------------------------------------- one completed import
    public Imports imports(CustomUserDetails actor) {
        String file = names.importFile();
        var jobs = db.queryForList("SELECT id FROM import_job WHERE created_by=? AND file_name=? ORDER BY created_at,id LIMIT 1", String.class, actor.getId(), file);
        String job;
        if (jobs.isEmpty()) {
            var codes = db.queryForList("""
                    SELECT k.code FROM catalog_sku k JOIN catalog_product p ON p.id=k.product_id JOIN sku_inventory i ON i.sku_id=k.id
                     WHERE p.status='PUBLISHED' AND p.content_origin='AI_CONCEPT' AND k.enabled=TRUE AND i.quantity>0 AND k.code LIKE CONCAT(?,'%')
                     ORDER BY k.code LIMIT 2""", String.class, names.skuPrefix());
            if (codes.isEmpty()) return new Imports(0);
            var csv = new StringBuilder("skuCode,delta,reason,note\n");
            for (String code : codes) csv.append(code).append(",1,RESTOCK,").append(IMPORT_NOTE).append('\n');
            var applied = imports.upload("INVENTORY_ADJUST", uuid("import-upload|" + String.join(";", codes)), file, csv.toString().getBytes(StandardCharsets.UTF_8), actor);
            job = (String) ((Map<?, ?>) applied.current()).get("id");
        } else job = jobs.get(0);
        var row = db.queryForMap("SELECT status,version FROM import_job WHERE id=?", job);
        if ("VALIDATED".equals(row.get("status")))
            imports.confirm(job, new ImportPayloads.Confirm(uuid("import-confirm|" + job), ((Number) row.get("version")).intValue(), true), actor);
        // The worker runs the rows as the confirming account, so it must finish while the seeder account is still enabled.
        // runOne() takes the oldest eligible job; on a fresh sandbox that is this one. Fail (rerunnable) rather than
        // disable the account with the demo import unfinished or partly failed.
        for (int n = 0; n < 50 && Set.of("QUEUED", "RUNNING").contains(status(job)); n++) if (importWorker.runOne() == null) break;
        if (!"COMPLETED".equals(status(job)))
            throw new IllegalStateException("示範匯入未完成（狀態 " + status(job) + "）；請確認沒有其他排隊中的匯入或租約後重跑");
        return new Imports(db.queryForObject("SELECT COUNT(*) FROM import_job WHERE created_by=? AND file_name=? AND status='COMPLETED'", Integer.class, actor.getId(), file));
    }
    private String status(String job) { return db.queryForObject("SELECT status FROM import_job WHERE id=?", String.class, job); }

    // ---------------------------------------------------------------- privacy: one pending deletion request, consent untouched
    public Privacy privacy(Collection<String> demoCustomers, List<String> unsupported) {
        var existing = customers.byEmail(names.privacyEmail());
        String owner;
        if (existing == null) {
            if (customers.byPhone(names.privacyPhone()) != null) { unsupported.add("privacy: 示範手機號碼已被其他會員使用，未建立刪除申請"); return counts(null, demoCustomers); }
            // The password exists only in memory for this one request; it is never stored or printed.
            // Registration and the request commit together, so a failure never leaves an account whose password is gone.
            String password = randomText(24);
            owner = tx.execute(st -> {
                String id = registration.register(new CustomerPayloads.Registration(password, names.privacyEmail(), names.privacyPhone())).getId();
                privacy.requestDeletion(id, uuid("privacy-deletion|" + id), password, PRIVACY_REASON);
                return id;
            });
        } else {
            owner = existing.getId();
            if (db.queryForObject("SELECT COUNT(*) FROM customer_deletion_request WHERE customer_id=?", Integer.class, owner) == 0)
                unsupported.add("privacy: 示範帳號已存在但沒有刪除申請（密碼不保存，無法補建）；請使用新的空沙盒 DB");
        }
        return counts(owner, demoCustomers);
    }
    private Privacy counts(String owner, Collection<String> demoCustomers) {
        int pending = owner == null ? 0 : db.queryForObject("SELECT COUNT(*) FROM customer_deletion_request WHERE customer_id=? AND status='REQUESTED'", Integer.class, owner);
        int granted = 0;
        for (String c : demoCustomers) { var consent = privacy.consent(c); if (consent.marketingEmail() || consent.marketingPush()) granted++; }
        return new Privacy(pending, granted);
    }
    private static boolean truthy(Object v) { return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() != 0; }
    private String randomText(int bytes) {
        byte[] b = new byte[bytes]; random.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
