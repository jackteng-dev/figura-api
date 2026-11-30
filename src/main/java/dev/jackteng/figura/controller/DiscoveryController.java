package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.ReviewPayloads.Personalization;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.Map;

@RestController
public class DiscoveryController {
    private final CalendarService calendar;
    private final RecommendationService recommendations;
    private final CatalogService catalog;
    public DiscoveryController(CalendarService calendar,RecommendationService recommendations,CatalogService catalog) {this.calendar=calendar;this.recommendations=recommendations;this.catalog=catalog;}
    @GetMapping("/catalog/calendar") public Result<?> calendar(@RequestParam(required=false) String from,@RequestParam(defaultValue="1") int months) {return Result.success(calendar.events(from,months,null));}
    @GetMapping(value="/catalog/calendar.ics",produces="text/calendar; charset=utf-8") public ResponseEntity<String> ics(@RequestParam(required=false) String from,@RequestParam(defaultValue="1") int months) {return calendarResponse(from,months,null);}
    @GetMapping(value={"/customer/calendar.ics","/mobile/customer/calendar.ics"},produces="text/calendar; charset=utf-8")
    public ResponseEntity<String> privateIcs(@AuthenticationPrincipal CustomerPrincipal p,@RequestParam(required=false) String from,@RequestParam(defaultValue="1") int months) {return calendarResponse(from,months,p.id());}
    private ResponseEntity<String> calendarResponse(String from,int months,String customer) {
        var builder=ResponseEntity.ok().contentType(MediaType.parseMediaType("text/calendar; charset=utf-8"));
        if(customer!=null)builder.header(HttpHeaders.CACHE_CONTROL,"private, no-store");
        return builder.body(CalendarService.ics(calendar.events(from,months,customer),Instant.now()));
    }
    @GetMapping("/catalog/products/{id}/recommendations") public Result<?> recommendations(@PathVariable String id) {return Result.success(recommendations.recommendations(id));}
    @GetMapping("/catalog/home-sections") public Result<?> home() {return Result.success(recommendations.home(calendar));}
    @GetMapping({"/customer/browsing","/mobile/customer/browsing"}) public Result<?> browsing(@AuthenticationPrincipal CustomerPrincipal p) {return Result.success(recommendations.browsing(p.id()));}
    /** Views are recorded by an explicit CSRF-protected (Cookie) or Bearer POST; detail GETs stay read-only. */
    @PostMapping({"/customer/browsing/{id}","/mobile/customer/browsing/{id}"}) public Result<?> record(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id) {recommendations.record(p.id(),id);return Result.success();}
    @DeleteMapping({"/customer/browsing","/mobile/customer/browsing"}) public Result<?> clear(@AuthenticationPrincipal CustomerPrincipal p) {recommendations.clear(p.id());return Result.success();}
    @GetMapping({"/customer/personalization","/mobile/customer/personalization"}) public Result<?> personalization(@AuthenticationPrincipal CustomerPrincipal p) {return Result.success(Map.of("enabled",recommendations.personalization(p.id())));}
    @PutMapping({"/customer/personalization","/mobile/customer/personalization"}) public Result<?> personalize(@AuthenticationPrincipal CustomerPrincipal p,@Valid @RequestBody Personalization in) {recommendations.personalization(p.id(),in.enabled());return Result.success(Map.of("enabled",in.enabled()));}
    @GetMapping({"/customer/catalog/products/{id}","/mobile/customer/catalog/products/{id}"}) public Result<?> customerDetail(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id) {return Result.success(catalog.publicDetail(id));}
}
