package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.FinancePayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.FulfillmentBatchService;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/admin/fulfillment")
public class FulfillmentBatchController {
    private final FulfillmentBatchService service;
    public FulfillmentBatchController(FulfillmentBatchService service) {this.service=service;}
    @GetMapping("/batches") public Result<?> list() {return Result.success(service.list());}
    @GetMapping("/batches/{id}") public Result<?> detail(@PathVariable String id) {return Result.success(service.detail(id));}
    @PostMapping("/batches") public Result<Applied> create(@Valid @RequestBody BatchCreate in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(service.create(in,actor));}
    @PostMapping("/batches/{id}/status") public Result<Applied> status(@PathVariable String id,@Valid @RequestBody BatchStatus in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(service.status(id,in,actor));}
    @GetMapping("/batches/{id}/pick-list") public Result<?> pickList(@PathVariable String id) {return Result.success(service.pickList(id));}
    @GetMapping("/batches/{id}/labels") public ResponseEntity<String> labels(@PathVariable String id) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html;charset=UTF-8")).header(HttpHeaders.CACHE_CONTROL,"no-store").header("X-Content-Type-Options","nosniff")
                .header("Content-Security-Policy","default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'").body(service.labels(id));
    }
    @GetMapping("/batches/{id}/export.csv") public ResponseEntity<String> export(@PathVariable String id) {return FinanceController.csv(service.export(id),"mock-fulfillment.csv");}
    @GetMapping("/exceptions") public Result<?> exceptions() {return Result.success(service.exceptions());}
    @PostMapping("/exceptions") public Result<Applied> exception(@Valid @RequestBody ShipmentException in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(service.exception(in,actor));}
    @PostMapping("/exceptions/{id}/resolve") public Result<Applied> resolve(@PathVariable String id,@Valid @RequestBody ReasonCommand in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(service.resolve(id,in,actor));}
}
