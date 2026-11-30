package dev.jackteng.figura.controller;

import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.pojo.CustomerPrincipal;
import dev.jackteng.figura.pojo.Result;
import dev.jackteng.figura.service.LoyaltyService;
import dev.jackteng.figura.service.LoyaltyService.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Commerce V3 Phase 2：會員等級、點數、購物金（顧客：網站 Cookie＋CSRF、App Bearer；員工：URL 權限＋即時授權）。 */
@RestController
public class LoyaltyController {
    private final LoyaltyService service;
    private final JdbcTemplate db;
    public LoyaltyController(LoyaltyService service, JdbcTemplate db) { this.service = service; this.db = db; }
    public record Birthday(LocalDate birthday) {}
    public record Referral(String code) {}

    @GetMapping({"/customer/loyalty", "/mobile/customer/loyalty"})
    public Result<Summary> summary(@AuthenticationPrincipal CustomerPrincipal user) { return Result.success(service.summary(user.id())); }
    @GetMapping({"/customer/loyalty/entries", "/mobile/customer/loyalty/entries"})
    public Result<List<Entry>> entries(@AuthenticationPrincipal CustomerPrincipal user, @RequestParam(defaultValue = "POINTS") String account,
                                       @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return Result.success(service.entries(user.id(), account, page, pageSize));
    }
    @PutMapping({"/customer/birthday", "/mobile/customer/birthday"})
    public Result<Summary> birthday(@AuthenticationPrincipal CustomerPrincipal user, @RequestBody Birthday in) { return Result.success(service.setBirthday(user.id(), in.birthday())); }
    @GetMapping({"/customer/referral", "/mobile/customer/referral"})
    public Result<Map<String, String>> referral(@AuthenticationPrincipal CustomerPrincipal user) { return Result.success(Map.of("code", service.referralCode(user.id()))); }
    @PostMapping({"/customer/referral", "/mobile/customer/referral"})
    public Result<Summary> applyReferral(@AuthenticationPrincipal CustomerPrincipal user, @RequestBody Referral in) { return Result.success(service.applyReferral(user.id(), in.code())); }
    @GetMapping({"/customer/order-tenders/{kind}/{orderId}", "/mobile/customer/order-tenders/{kind}/{orderId}"})
    public Result<List<Tender>> tenders(@AuthenticationPrincipal CustomerPrincipal user, @PathVariable String kind, @PathVariable String orderId) {
        if (!kind.matches("STOCK|PREORDER") || !orderId.matches("[0-9a-f-]{36}")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訂單");
        String table = kind.equals("STOCK") ? "customer_order" : "preorder_order";
        if (db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=? AND customer_id=?", Integer.class, orderId, user.id()) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訂單");
        return Result.success(service.tendersOf(kind, orderId));
    }

    @GetMapping("/admin/member-tiers") public Result<List<TierView>> tiers() { return Result.success(service.tiers()); }
    @PostMapping("/admin/member-tiers") public Result<TierView> createTier(@RequestBody TierWrite in, @AuthenticationPrincipal CustomUserDetails actor) { return Result.success(service.saveTier(null, in, actor)); }
    @PutMapping("/admin/member-tiers/{id}") public Result<TierView> updateTier(@PathVariable String id, @RequestBody TierWrite in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.saveTier(id, in, actor));
    }
    @GetMapping("/admin/members") public Result<List<Member>> members(@RequestParam(required = false) String q, @RequestParam(required = false) String tierId,
                                                                    @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize) {
        return Result.success(service.members(q, tierId, page, pageSize));
    }
    @GetMapping("/admin/member-segments") public Result<List<Segment>> segments() { return Result.success(service.segments()); }
    @GetMapping("/admin/members/{id}") public Result<MemberDetail> member(@PathVariable String id) { return Result.success(service.member(id)); }
    @PostMapping("/admin/members/{id}/adjustments") public Result<Entry> adjust(@PathVariable String id, @RequestBody Adjust in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.adjust(id, in, actor));
    }
    @PutMapping("/admin/members/{id}/birthday") public Result<Summary> staffBirthday(@PathVariable String id, @RequestBody Birthday in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.staffBirthday(id, in.birthday(), actor));
    }
}
