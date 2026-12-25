package dev.jackteng.figura.config;

import dev.jackteng.figura.dto.I18nPayloads;
import dev.jackteng.figura.dto.PromotionPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.ExchangeRateService;
import dev.jackteng.figura.service.LoyaltyService;
import dev.jackteng.figura.service.PromotionService;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Commerce V3 P14: Seeder v3 additions for the public sandbox.
 * <ul>
 * <li>Runs after the v2 seed (same system actor, same lock); v2 data and its acceptance numbers are untouched.</li>
 * <li>Every addition is clearly fictional ("沙盒示範") and is created through the normal services
 *     (validation, versions, audits). A feature whose flag is off is skipped and reported, never forced on.</li>
 * <li>Idempotent: existing demo data is detected by its fixed name/code/content before anything is created,
 *     so a rerun after a partial failure reuses it instead of duplicating (activation and points use
 *     deterministic command ids as a second guard).</li>
 * </ul>
 * The result is reported separately from v2 as the v3 baseline ({@link Baseline}).
 */
@Component
public class SandboxSeederV3 {
    static final String PROMOTION_NAME = "沙盒示範：全館 9 折（虛構）", COUPON_CODE = "SANDBOX10";
    static final String POINTS_REASON = "沙盒示範點數（虛構，非實際回饋）", RATE_NOTE = "沙盒示範匯率（固定值，非即時匯率）";
    static final long POINTS = 500;
    static final Map<String, String> RATES = new LinkedHashMap<>(Map.of("USD", "32.50", "JPY", "0.21"));

    /**
     * v3 baseline, reported next to (not instead of) the v2 numbers. The first five keys are the accepted baseline and keep
     * their names; the closeout demo parts are new keys (omitted when their flag is off and listed in {@code skipped}).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Baseline(int promotions, int couponCodes, int loyaltyGrants, int exchangeRates, List<String> skipped,
                           SandboxSeederV3Demo.Translations translations, SandboxSeederV3Demo.RiskRules riskRules,
                           SandboxSeederV3Demo.Stock stock, SandboxSeederV3Demo.Imports imports, SandboxSeederV3Demo.Privacy privacy,
                           List<String> unsupported, SandboxSeederV3Demo.Models models) {
        public Baseline(int promotions, int couponCodes, int loyaltyGrants, int exchangeRates, List<String> skipped) {
            this(promotions, couponCodes, loyaltyGrants, exchangeRates, skipped, null, null, null, null, null, null, null);
        }
    }

    private final JdbcTemplate db; private final PromotionService promotions; private final LoyaltyService loyalty; private final ExchangeRateService rates;
    public SandboxSeederV3(JdbcTemplate db, PromotionService promotions, LoyaltyService loyalty, ExchangeRateService rates) {
        this.db = db; this.promotions = promotions; this.loyalty = loyalty; this.rates = rates;
    }

    private SandboxSeederV3Demo demo;
    /** Optional so the original v3 parts keep working in contexts that do not build the closeout demo parts. */
    @Autowired(required = false) void demo(SandboxSeederV3Demo demo) { this.demo = demo; }

    static String uuid(String key) { return UUID.nameUUIDFromBytes(("figura-sandbox-v3|" + key).getBytes(StandardCharsets.UTF_8)).toString(); }

    public Baseline populate(CustomUserDetails actor, Collection<String> demoCustomers) { return populate(actor, demoCustomers, List.of()); }

    /** @param sampleCustomers fictional sample buyers (excluding the shared built-in member), in seed order */
    public Baseline populate(CustomUserDetails actor, Collection<String> demoCustomers, List<String> sampleCustomers) {
        var skipped = new ArrayList<String>();
        // 1. One site-wide coupon promotion (CODE trigger), active for a year from first seed.
        if (promotions.enabled()) promotion(actor, skipped); else skipped.add("promotions: shop.promotions.enabled=false");
        // 2. Demo points for each demo member (fixed amount, clearly labelled).
        if (loyalty.enabled()) for (String customer : demoCustomers) points(actor, customer); else skipped.add("loyalty: shop.loyalty.enabled=false");
        // 3. Fixed reference rates (public display still follows shop.fx.enabled).
        for (var e : RATES.entrySet()) rate(actor, e.getKey(), e.getValue());
        var base = baseline(demoCustomers, skipped);
        if (demo == null) return base;
        // 4. Closeout demo parts: translations, risk rules, multi-warehouse stock, an import, privacy (item H).
        var d = demo.populate(actor, demoCustomers, sampleCustomers);
        var allSkipped = new ArrayList<>(base.skipped()); allSkipped.addAll(d.skipped());
        return new Baseline(base.promotions(), base.couponCodes(), base.loyaltyGrants(), base.exchangeRates(), List.copyOf(allSkipped),
                d.translations(), d.riskRules(), d.stock(), d.imports(), d.privacy(), d.unsupported(), d.models());
    }

    /** Additional public campaigns are separate from the original CODE baseline. */
    public void storefrontOffers(CustomUserDetails actor) {
        if (promotions.enabled()) SandboxOffers.seed(db, promotions, actor, OffsetDateTime.now(ZoneOffset.ofHours(8)));
    }

    private void promotion(CustomUserDetails actor, List<String> skipped) {
        // Ownership: only a promotion created by this seeder's system account, holding exactly the demo code, is reused.
        var named = db.queryForList("SELECT id,status,version,created_by FROM promotion WHERE name=? ORDER BY created_at DESC", PROMOTION_NAME);
        for (var row : named) {
            Object by = row.get("created_by");
            if (by == null || ((Number) by).intValue() != actor.getId())
                throw new IllegalStateException("已有同名活動「" + PROMOTION_NAME + "」但不是沙盒初始化建立；拒絕接手");
        }
        var codeOwner = db.queryForList("SELECT c.promotion_id FROM promotion_code c WHERE c.code=?", String.class, COUPON_CODE);
        if (!codeOwner.isEmpty() && named.stream().noneMatch(r -> r.get("id").equals(codeOwner.get(0))))
            throw new IllegalStateException("優惠碼 " + COUPON_CODE + " 已被非沙盒示範活動使用；拒絕接手");
        String id; String status; int version;
        if (!named.isEmpty()) {
            var latest = named.get(0);
            id = (String) latest.get("id"); status = (String) latest.get("status"); version = ((Number) latest.get("version")).intValue();
            if (!codeOwner.isEmpty() && !codeOwner.get(0).equals(id) || codeOwner.isEmpty())
                throw new IllegalStateException("沙盒示範活動與優惠碼 " + COUPON_CODE + " 的關聯不一致；拒絕接手");
            if ("ENDED".equals(status)) { skipped.add("promotions: 示範活動已結束，不重新啟用"); return; }   // never revive
        } else {
            var now = OffsetDateTime.now(ZoneOffset.ofHours(8)).withNano(0);
            // Existence is decided by name + creator + code above, so a fresh command id is safe and avoids stale replays.
            var in = new PromotionPayloads.Write(UUID.randomUUID().toString(), null, PROMOTION_NAME,
                    "公開沙盒示範用的優惠活動，結帳輸入優惠碼 " + COUPON_CODE + " 可享 9 折。本站付款為模擬，不會實際收款。",
                    "PERCENT_OFF", "CODE", "ALL", "ALL", null, 10, null, null, null, null, null, null, 0L, 500L, false, 100,
                    now.minusMinutes(1), now.plusDays(365), null, 10000, 1, null, null, List.of(COUPON_CODE), null);
            var applied = promotions.create(in, actor);
            id = applied.promotion().summary().id(); status = applied.promotion().summary().status(); version = applied.promotion().summary().version();
        }
        if (status.equals("DRAFT"))
            promotions.status(id, new PromotionPayloads.StatusChange(uuid("promotion|activate|" + id), version, "ACTIVE", "沙盒初始化啟用示範活動"), actor);
    }

    private void points(CustomUserDetails actor, String customer) {
        boolean granted = !db.queryForList("SELECT request_id FROM loyalty_command WHERE customer_id=? AND reason=? LIMIT 1", customer, POINTS_REASON).isEmpty();
        if (!granted) loyalty.adjust(customer, new LoyaltyService.Adjust(uuid("points|" + customer), "POINTS", POINTS, POINTS_REASON), actor);
    }

    private void rate(CustomUserDetails actor, String currency, String value) {
        if (!db.queryForList("SELECT id FROM exchange_rate WHERE currency=? LIMIT 1", currency).isEmpty()) return;   // never overwrite real history
        rates.save(new I18nPayloads.RateWrite(UUID.randomUUID().toString(), currency, new BigDecimal(value), null, RATE_NOTE, false), actor);
    }

    private Baseline baseline(Collection<String> customers, List<String> skipped) {
        int promos = db.queryForObject("SELECT COUNT(*) FROM promotion WHERE name=? AND status='ACTIVE'", Integer.class, PROMOTION_NAME);
        int codes = db.queryForObject("SELECT COUNT(*) FROM promotion_code c JOIN promotion p ON p.id=c.promotion_id WHERE p.name=? AND c.code=?", Integer.class, PROMOTION_NAME, COUPON_CODE);
        int grants = 0;
        for (String c : customers) grants += db.queryForObject("SELECT COUNT(*) FROM loyalty_command WHERE customer_id=? AND reason=?", Integer.class, c, POINTS_REASON) > 0 ? 1 : 0;
        int fx = db.queryForObject("SELECT COUNT(DISTINCT currency) FROM exchange_rate WHERE currency IN ('USD','JPY')", Integer.class);
        return new Baseline(promos, codes, grants, fx, List.copyOf(skipped));
    }
}
