package dev.jackteng.figura.config;

import dev.jackteng.figura.dto.PromotionPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.PromotionService;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

/** Only invoked from the locked, explicit Figura demo seed. Never a startup runner. */
final class SandboxOffers {
    private SandboxOffers() {}

    private record Offer(String name, String description, String kind, String trigger, String audience,
                         long minimum, int priority, Long amount, Integer percent, List<PromotionPayloads.Tier> tiers) {}

    private static final List<Offer> OFFERS = List.of(
            new Offer("新會員見面禮", "首次購物滿額現折，限尚未有付款紀錄的會員。",
                    "AMOUNT_OFF", "AUTO", "NEW_MEMBER", 1000, 10, 100L, null, null),
            new Offer("收藏家限定", "現貨與預購商品都適用，單件也享優惠。",
                    "PERCENT_OFF", "AUTO", "ALL", 0, 11, null, 5, null),
            new Offer("滿額免運券", "先領券，結帳時選用。可與商品折扣一起使用。",
                    "FREE_SHIPPING", "CLAIM", "ALL", 2000, 12, null, null, null),
            new Offer("多件優惠", "同款或不同款都能合計件數，滿兩件即享優惠。",
                    "MULTI_BUY", "AUTO", "ALL", 0, 13, null, null, List.of(new PromotionPayloads.Tier(2L, 10L)))
    );

    static void seed(JdbcTemplate db, PromotionService promotions, CustomUserDetails actor, OffsetDateTime now) {
        var start = now.withNano(0).minusMinutes(1);
        // Every freshly rebuilt demo gets a year. Re-running on the same data never extends a campaign.
        var end = now.plusYears(1).minusDays(1).withHour(23).withMinute(59).withSecond(0).withNano(0);
        for (var offer : OFFERS) {
            var request = SandboxSeederV3.uuid("storefront-create|" + offer.kind());
            // Leave other creators, same-name manually created offers and edited drafts alone.
            // Recover only an untouched draft if the process stopped between create and activate.
            var matches = db.queryForList("""
                    SELECT p.id,p.name,p.status,p.version,p.created_by,a.actor_id,a.after_version
                    FROM promotion p LEFT JOIN promotion_audit a
                      ON a.promotion_id=p.id AND a.action='CREATE' AND a.request_id=?
                    WHERE p.name=? OR a.request_id IS NOT NULL
                    """, request, offer.name());
            String id;
            int version;
            if (matches.isEmpty()) {
                var body = new PromotionPayloads.Write(request, null, offer.name(), offer.description(),
                        offer.kind(), offer.trigger(), offer.audience(), "ALL", offer.amount(), offer.percent(),
                        offer.tiers(), null, null, null, null, null, offer.minimum(), null, false, offer.priority(),
                        start, end, null, null, "NEW_MEMBER".equals(offer.audience()) ? 1 : null, null, null, null, null);
                var created = promotions.create(body, actor).promotion().summary();
                if (!"DRAFT".equals(created.status())) continue;
                id = created.id();
                version = created.version();
            } else {
                if (matches.size() != 1) continue;
                var row = matches.get(0);
                if (!offer.name().equals(row.get("name")) || !"DRAFT".equals(row.get("status"))
                        || !(row.get("actor_id") instanceof Number owner) || owner.intValue() != actor.getId()
                        || !(row.get("created_by") instanceof Number creator) || creator.intValue() != actor.getId()
                        || !row.get("version").equals(row.get("after_version"))) continue;
                id = (String) row.get("id");
                version = ((Number) row.get("version")).intValue();
            }
            promotions.status(id, new PromotionPayloads.StatusChange(
                    SandboxSeederV3.uuid("storefront-activate|" + id), version, "ACTIVE", "初始化公開展示優惠"), actor);
        }
    }
}
