package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.CheckoutPayloads.*;
import dev.jackteng.figura.pojo.CustomerPrincipal;
import dev.jackteng.figura.pojo.Result;
import dev.jackteng.figura.service.CheckoutService;
import dev.jackteng.figura.service.PickupCatalog;
import dev.jackteng.figura.dto.ShippingPayloads.PickupStore;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import java.util.List;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** 統一結帳（網站 Cookie＋CSRF、App Bearer）。owner 只取 Principal；價格與分組都由伺服器計算。 */
@RestController @RequestMapping({"/customer/checkout", "/mobile/customer/checkout"})
public class CheckoutController {
    private final CheckoutService service;
    private final PickupCatalog pickup;
    public CheckoutController(CheckoutService service, PickupCatalog pickup) { this.service = service; this.pickup = pickup; }
    /** 報價含運費：shippingMethod＝HOME／CVS、deliveryStrategy＝SPLIT／COMBINED（省略為宅配、分開寄）。 */
    @GetMapping("/quote") public Result<Quote> quote(@AuthenticationPrincipal CustomerPrincipal user,
            @RequestParam(defaultValue = "HOME") String shippingMethod, @RequestParam(defaultValue = "SPLIT") String deliveryStrategy,
            @RequestParam(required = false) java.util.List<String> couponCodes, @RequestParam(required = false) java.util.List<String> couponIds,
            @RequestParam(defaultValue = "0") long pointsToUse, @RequestParam(defaultValue = "0") long creditToUse,
            // 直接購買報價（不讀購物車）：現貨 productId＋skuId，或預購 batchId；quantity 1–100
            @RequestParam(required = false) String productId, @RequestParam(required = false) String skuId,
            @RequestParam(required = false) String batchId, @RequestParam(required = false) Integer quantity) {
        if (pointsToUse < 0 || creditToUse < 0 || pointsToUse > 99999999 || creditToUse > 99999999)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "點數或購物金數量不正確");
        if (!shippingMethod.matches("HOME|CVS") || !deliveryStrategy.matches("SPLIT|COMBINED")) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "配送選項不正確");
        // Commerce V3：優惠碼與會員優惠券（各最多 3 個）
        var codes = couponCodes == null ? java.util.List.<String>of() : couponCodes.stream().map(c -> c.trim().toUpperCase(java.util.Locale.ROOT)).distinct().sorted().toList();
        var coupons = couponIds == null ? java.util.List.<String>of() : couponIds.stream().distinct().sorted().toList();
        if (codes.size() > 3 || coupons.size() > 3 || codes.stream().anyMatch(c -> !c.matches("[A-Z0-9][A-Z0-9_-]{2,31}"))
                || coupons.stream().anyMatch(c -> !c.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "優惠碼或優惠券格式不正確");
        Direct direct = null;
        if (productId != null || skuId != null || batchId != null || quantity != null) {
            String uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
            if (quantity == null || quantity < 1 || quantity > 100 || java.util.stream.Stream.of(productId, skuId, batchId).anyMatch(v -> v != null && !v.matches(uuid)))
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "直接購買的品項或數量不正確");
            direct = new Direct(productId, skuId, batchId, quantity);
        }
        return Result.success(service.quote(user.id(), shippingMethod, deliveryStrategy, codes, coupons, pointsToUse, creditToUse, direct));
    }
    @GetMapping(value="/pickup-stores", params="!catalog")
    public Result<List<PickupStore>> stores(@RequestParam(required=false) String storeId) {
        return Result.success(storeId == null ? pickup.snapshot().directory().stores() : pickup.store(storeId).stream().toList());
    }

    @GetMapping(value="/pickup-stores", params="catalog=1", produces="application/json")
    public ResponseEntity<?> directory(@RequestHeader(value="Accept-Encoding", defaultValue="") String encodings) {
        var view = pickup.snapshot();
        var response = ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).varyBy("Accept-Encoding");
        if (view.gzip().length > 0 && java.util.Arrays.stream(encodings.split(",")).anyMatch(e -> e.trim().equalsIgnoreCase("gzip")))
            return response.header("Content-Encoding","gzip").body(view.gzip());
        return response.body(Result.success(view.directory()));
    }

    @GetMapping("/requests/{requestId}")
    public Result<Placed> lookup(@AuthenticationPrincipal CustomerPrincipal user, @PathVariable java.util.UUID requestId) {
        return Result.success(service.lookup(user.id(), requestId.toString()));
    }

    @PostMapping public Result<Placed> place(@AuthenticationPrincipal CustomerPrincipal user, @RequestBody @Valid Place input) { return Result.success(service.place(user.id(), input)); }
}
