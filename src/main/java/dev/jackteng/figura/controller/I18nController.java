package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.I18nPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class I18nController {
    private final CatalogTranslationService translations;private final ExchangeRateService rates;private final FxAutoUpdater fxAuto;
    public I18nController(CatalogTranslationService translations,ExchangeRateService rates,FxAutoUpdater fxAuto) {this.translations=translations;this.rates=rates;this.fxAuto=fxAuto;}
    @GetMapping("/admin/products/{id}/translations") public Result<?> products(@PathVariable String id) {return Result.success(translations.read("PRODUCT",id));}
    @PutMapping("/admin/products/{id}/translations/{locale}") public Result<?> product(@PathVariable String id,@PathVariable String locale,@Valid @RequestBody ProductWrite in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(translations.product(id,locale,in,actor));}
    @GetMapping("/admin/masters/{id}/translations") public Result<?> masters(@PathVariable String id) {return Result.success(translations.read("MASTER",id));}
    @PutMapping("/admin/masters/{id}/translations/{locale}") public Result<?> master(@PathVariable String id,@PathVariable String locale,@Valid @RequestBody MasterWrite in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(translations.master(id,locale,in,actor));}
    @GetMapping({"/catalog/exchange-rates","/mobile/catalog/exchange-rates"}) public Result<?> publicRates() {return Result.success(rates.publicRates());}
    @GetMapping("/admin/exchange-rates") public Result<?> adminRates(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {return Result.success(rates.admin(page,pageSize).withAuto(fxAuto.status()));}
    @PostMapping("/admin/exchange-rates") public Result<?> rate(@Valid @RequestBody RateWrite in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(rates.save(in,actor));}
}
