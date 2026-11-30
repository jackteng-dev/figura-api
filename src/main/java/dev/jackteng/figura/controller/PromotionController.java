package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.PromotionPayloads.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.pojo.CustomerPrincipal;
import dev.jackteng.figura.pojo.Result;
import dev.jackteng.figura.service.PromotionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Commerce V3 Phase 1：促銷與優惠券。
 * 員工端（URL 權限＋寫入時即時核對 grant）、顧客端（網站 Cookie＋CSRF、App Bearer）、公開活動列表。
 */
@RestController
public class PromotionController {
    private final PromotionService service;
    private final JdbcTemplate db;
    public PromotionController(PromotionService service, JdbcTemplate db) { this.service = service; this.db = db; }

    // ---- 公開 ----
    @GetMapping("/catalog/promotions") public Result<List<Public>> publicList() { return Result.success(service.publicList(null)); }

    // ---- 顧客 ----
    @GetMapping({"/customer/promotions", "/mobile/customer/promotions"})
    public Result<List<Public>> customerList(@AuthenticationPrincipal CustomerPrincipal user) { return Result.success(service.publicList(user.id())); }
    @PostMapping({"/customer/promotions/{id}/claim", "/mobile/customer/promotions/{id}/claim"})
    public Result<Coupon> claim(@AuthenticationPrincipal CustomerPrincipal user, @PathVariable String id, @RequestBody @Valid Claim in) {
        return Result.success(service.claim(user.id(), id, in));
    }
    @GetMapping({"/customer/coupons", "/mobile/customer/coupons"})
    public Result<List<Coupon>> coupons(@AuthenticationPrincipal CustomerPrincipal user) { return Result.success(service.coupons(user.id())); }
    /** 本人訂單的折扣明細（kind＝STOCK／PREORDER）。 */
    @GetMapping({"/customer/order-discounts/{kind}/{orderId}", "/mobile/customer/order-discounts/{kind}/{orderId}"})
    public Result<List<PromotionService.OrderDiscount>> orderDiscounts(@AuthenticationPrincipal CustomerPrincipal user, @PathVariable String kind, @PathVariable String orderId) {
        if (!kind.matches("STOCK|PREORDER") || !orderId.matches("[0-9a-f-]{36}")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訂單");
        String table = kind.equals("STOCK") ? "customer_order" : "preorder_order";
        if (db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=? AND customer_id=?", Integer.class, orderId, user.id()) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訂單");
        return Result.success(service.forOrder(kind, orderId));
    }

    // ---- 員工 ----
    @GetMapping("/admin/promotions") public Result<List<Summary>> list(@RequestParam(required = false) String status) { return Result.success(service.list(status)); }
    @GetMapping("/admin/promotions/{id}") public Result<Detail> detail(@PathVariable String id) { return Result.success(service.detail(id)); }
    @PostMapping("/admin/promotions") public Result<Applied> create(@RequestBody @Valid Write in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.create(in, actor));
    }
    @PutMapping("/admin/promotions/{id}") public Result<Applied> update(@PathVariable String id, @RequestBody @Valid Write in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.update(id, in, actor));
    }
    @PostMapping("/admin/promotions/{id}/status") public Result<Applied> status(@PathVariable String id, @RequestBody @Valid StatusChange in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.status(id, in, actor));
    }
    @PostMapping("/admin/promotions/{id}/codes") public Result<Applied> codes(@PathVariable String id, @RequestBody @Valid AddCodes in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.addCodes(id, in, actor));
    }
    @PostMapping("/admin/promotions/{id}/grants") public Result<Granted> grant(@PathVariable String id, @RequestBody @Valid Grant in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.grant(id, in, actor));
    }
    @PostMapping("/admin/promotions/preview") public Result<PreviewResult> preview(@RequestBody @Valid Preview in, @AuthenticationPrincipal CustomUserDetails actor) {
        return Result.success(service.preview(in, actor));
    }
    /** 員工查看訂單折扣明細（沿用訂單詳情權限路徑）。 */
    @GetMapping("/admin/promotions/order-discounts/{kind}/{orderId}")
    public Result<List<PromotionService.OrderDiscount>> staffOrderDiscounts(@PathVariable String kind, @PathVariable String orderId) {
        if (!kind.matches("STOCK|PREORDER")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到訂單");
        return Result.success(service.forOrder(kind, orderId));
    }
}
