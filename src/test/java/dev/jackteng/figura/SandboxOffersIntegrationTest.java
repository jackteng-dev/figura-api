package dev.jackteng.figura;

import dev.jackteng.figura.config.SandboxSeederV3;
import dev.jackteng.figura.dto.PromotionPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.PromotionService;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
@Transactional(isolation = Isolation.READ_COMMITTED)
class SandboxOffersIntegrationTest extends FinanceIntegrationSupport {
    @Autowired SandboxSeederV3 seed;
    @Autowired PromotionService promotions;

    private CustomUserDetails offerActor() {
        int id = jdbc.queryForObject("SELECT id FROM user WHERE username='shop_admin'", Integer.class);
        return new CustomUserDetails("shop_admin", id, List.of());
    }

    @Test void publicOffersSurviveRepeatedSeedingWithoutChangingUserDecisions() {
        var actor = offerActor();
        var names = Set.of("新會員見面禮", "收藏家限定", "滿額免運券", "多件優惠");
        assertTrue(promotions.publicList(null).stream().noneMatch(p -> names.contains(p.name())));
        seed.storefrontOffers(actor);
        var offers = promotions.publicList(null).stream().filter(p -> names.contains(p.name()))
                .collect(Collectors.toMap(PromotionPayloads.Public::name, p -> p));
        assertEquals(names, offers.keySet());
        var first = offers.get("新會員見面禮");
        assertEquals("NEW_MEMBER", first.audience());
        assertEquals(1000, first.minSubtotalTwd());
        assertEquals(100L, first.amountTwd());
        assertEquals(5, offers.get("收藏家限定").percent());
        var shipping = offers.get("滿額免運券");
        assertEquals("CLAIM", shipping.triggerMode());
        assertEquals("FREE_SHIPPING", shipping.kind());
        assertEquals(2000, shipping.minSubtotalTwd());
        assertEquals(List.of(new PromotionPayloads.Tier(2L, 10L)), offers.get("多件優惠").tiers());
        assertEquals(3, offers.values().stream().filter(o -> o.triggerMode().equals("AUTO")).count());
        seed.storefrontOffers(actor);
        assertTrue(promotions.publicList(null).containsAll(offers.values()));
        var version = jdbc.queryForObject("SELECT version FROM promotion WHERE id=?", Integer.class, first.id());
        promotions.status(first.id(), new PromotionPayloads.StatusChange(
                UUID.randomUUID().toString(), version, "PAUSED", "seed replay test"), actor);
        seed.storefrontOffers(actor);
        assertEquals("PAUSED", jdbc.queryForObject("SELECT status FROM promotion WHERE id=?", String.class, first.id()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM promotion WHERE name='新會員見面禮'", Integer.class));
    }

    @Test void doesNotTakeOverAnUnrelatedDraftEvenWithSameOwnerAndName() {
        var now = OffsetDateTime.now();
        var actor = offerActor();
        var draft = promotions.create(new PromotionPayloads.Write(UUID.randomUUID().toString(), null,
                "收藏家限定", "Test draft", "PERCENT_OFF", "AUTO", "ALL", "ALL",
                null, 3, null, null, null, null, null, null, 0L, null, false, 1,
                now.minusMinutes(1), now.plusDays(2), null, null, null, null, null, null, null), actor);
        seed.storefrontOffers(actor);
        assertEquals("DRAFT", jdbc.queryForObject("SELECT status FROM promotion WHERE id=?",
                String.class, draft.promotion().summary().id()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM promotion WHERE name='收藏家限定'", Integer.class));
    }
}
