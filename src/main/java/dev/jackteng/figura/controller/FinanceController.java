package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.FinancePayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.InvoiceService;
import dev.jackteng.figura.service.ReconciliationService;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.OffsetDateTime;
import java.util.*;

/** §3 finance simulation, web Cookie/CSRF and native Bearer aliases share services. */
@RestController
public class FinanceController {
    private final ReconciliationService recon;private final InvoiceService invoices;
    public FinanceController(ReconciliationService recon,InvoiceService invoices) {this.recon=recon;this.invoices=invoices;}
    @GetMapping("/admin/finance/recon-batches") public Result<?> batches() {return Result.success(recon.list());}
    @GetMapping("/admin/finance/recon-batches/{id}") public Result<?> batch(@PathVariable String id) {return Result.success(recon.detail(id));}
    @PostMapping("/admin/finance/recon-batches") public Result<Applied> create(@Valid @RequestBody ReconCreate in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(recon.create(in,actor));}
    @PostMapping("/admin/finance/recon-batches/{id}/statement") public Result<Applied> statement(@PathVariable String id,@Valid @RequestBody Statement in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(recon.statement(id,in,actor));}
    @PostMapping("/admin/finance/recon-items/{id}/resolve") public Result<Applied> resolve(@PathVariable String id,@Valid @RequestBody ReasonCommand in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(recon.resolve(id,in,actor));}
    @PostMapping("/admin/finance/recon-batches/{id}/close") public Result<Applied> close(@PathVariable String id,@Valid @RequestBody VersionCommand in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(recon.close(id,in,actor));}
    @GetMapping("/admin/finance/recon-batches/{id}/export.csv") public ResponseEntity<String> export(@PathVariable String id) {return csv(recon.export(id),"mock-reconciliation.csv");}
    @GetMapping("/admin/finance/summary") public Result<?> summary(@RequestParam OffsetDateTime from,@RequestParam OffsetDateTime to) {return Result.success(recon.summary(from,to));}
    @GetMapping({"/customer/invoice-profile","/mobile/customer/invoice-profile"}) public Result<?> profile(@AuthenticationPrincipal CustomerPrincipal user) {return Result.success(invoices.profile(user.id()));}
    @PutMapping({"/customer/invoice-profile","/mobile/customer/invoice-profile"}) public Result<?> profile(@AuthenticationPrincipal CustomerPrincipal user,@Valid @RequestBody Profile in) {return Result.success(invoices.profile(user.id(),in));}
    @GetMapping({"/customer/invoices","/mobile/customer/invoices"}) public Result<?> mine(@AuthenticationPrincipal CustomerPrincipal user) {return Result.success(invoices.customerInvoices(user.id()));}
    @GetMapping("/admin/finance/invoices") public Result<?> invoices(@RequestParam(required=false) String status,@RequestParam(required=false) OffsetDateTime from,@RequestParam(required=false) OffsetDateTime to,@RequestParam(required=false) String q) {return Result.success(invoices.list(status,from,to,q));}
    @GetMapping("/admin/finance/invoices/{id}") public Result<?> invoice(@PathVariable String id) {return Result.success(invoices.detail(id));}
    @PostMapping("/admin/finance/invoices/issue") public Result<Applied> issue(@Valid @RequestBody Issue in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(invoices.issue(in,actor));}
    @PostMapping("/admin/finance/invoices/{id}/void") public Result<Applied> voidInvoice(@PathVariable String id,@Valid @RequestBody ReasonCommand in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(invoices.voidInvoice(id,in,actor));}
    @PostMapping("/admin/finance/invoices/{id}/allowances") public Result<Applied> allowance(@PathVariable String id,@Valid @RequestBody Allowance in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(invoices.allowance(id,in,actor));}
    static ResponseEntity<String> csv(String body,String name) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+name+"\"")
                .header(HttpHeaders.CACHE_CONTROL,"no-store").header("X-Content-Type-Options","nosniff").body(body);
    }
}
