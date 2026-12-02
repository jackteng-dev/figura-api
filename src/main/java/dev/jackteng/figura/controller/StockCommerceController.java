package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.StockPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.time.OffsetDateTime;

/** §4 P3 endpoints. Each route/method has a distinct permission in V38. */
@RestController
public class StockCommerceController {
    private final StockInventoryService inventory;private final PurchasingService purchasing;private final StockReportService reports;
    public StockCommerceController(StockInventoryService inventory,PurchasingService purchasing,StockReportService reports) {this.inventory=inventory;this.purchasing=purchasing;this.reports=reports;}
    @GetMapping("/admin/inventory/warehouses") public Result<?> warehouses() {return Result.success(inventory.warehouses());}
    @PostMapping("/admin/inventory/warehouses") public Result<?> createWarehouse(@Valid @RequestBody Warehouse in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.warehouse(null,in,actor));}
    @PutMapping("/admin/inventory/warehouses/{id}") public Result<?> updateWarehouse(@PathVariable String id,@Valid @RequestBody Warehouse in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.warehouse(id,in,actor));}
    @DeleteMapping("/admin/inventory/warehouses/{id}") public Result<?> deleteWarehouse(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.deleteWarehouse(id,in,actor));}
    @GetMapping("/admin/inventory/locations") public Result<?> locations(@RequestParam String warehouse) {return Result.success(inventory.locations(warehouse));}
    @PostMapping("/admin/inventory/locations") public Result<?> createLocation(@Valid @RequestBody Location in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.location(null,in,actor));}
    @PutMapping("/admin/inventory/locations/{id}") public Result<?> updateLocation(@PathVariable String id,@Valid @RequestBody Location in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.location(id,in,actor));}
    @DeleteMapping("/admin/inventory/locations/{id}") public Result<?> deleteLocation(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.deleteLocation(id,in,actor));}
    @GetMapping("/admin/inventory/balances") public Result<?> balances(@RequestParam(required=false) String sku,@RequestParam(required=false) String warehouse) {return Result.success(inventory.balances(sku,warehouse));}
    @GetMapping("/admin/inventory/movements") public Result<?> movements(@RequestParam(required=false) String sku) {return Result.success(inventory.movements(sku));}
    @PostMapping("/admin/inventory/initializations") public Result<?> initialize(@Valid @RequestBody Initialize in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.initialize(in,actor));}
    @PostMapping("/admin/inventory/transfers") public Result<?> transfers(@Valid @RequestBody Move in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.move("transfers",in,actor));}
    @PostMapping("/admin/inventory/quarantine") public Result<?> quarantine(@Valid @RequestBody Move in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.move("quarantine",in,actor));}
    @PostMapping("/admin/inventory/release") public Result<?> release(@Valid @RequestBody Move in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.move("release",in,actor));}
    @PostMapping("/admin/inventory/scrap") public Result<?> scrap(@Valid @RequestBody Move in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.move("scrap",in,actor));}
    @PutMapping("/admin/inventory/policies/{sku}") public Result<?> policy(@PathVariable String sku,@Valid @RequestBody Policy in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.policy(sku,in,actor));}
    @GetMapping("/admin/inventory/low-stock") public Result<?> lowStock() {return Result.success(inventory.lowStock());}
    @GetMapping("/admin/inventory/stocktakes") public Result<?> stocktakes() {return Result.success(inventory.stocktakes());}
    @GetMapping("/admin/inventory/stocktakes/{id}") public Result<?> stocktake(@PathVariable String id) {return Result.success(inventory.take(id));}
    @PostMapping("/admin/inventory/stocktakes") public Result<?> createTake(@Valid @RequestBody TakeCreate in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.createTake(in,actor));}
    @PutMapping("/admin/inventory/stocktakes/{id}/lines") public Result<?> counts(@PathVariable String id,@Valid @RequestBody Counts in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.counts(id,in,actor));}
    @PostMapping("/admin/inventory/stocktakes/{id}/count") public Result<?> takecount(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.takeCommand(id,"count",in,actor));}
    @PostMapping("/admin/inventory/stocktakes/{id}/post") public Result<?> takepost(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.takeCommand(id,"post",in,actor));}
    @PostMapping("/admin/inventory/stocktakes/{id}/cancel") public Result<?> takecancel(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(inventory.takeCommand(id,"cancel",in,actor));}
    @GetMapping("/admin/inventory/reports/aging") public Result<?> aging() {return Result.success(reports.aging());}
    @GetMapping("/admin/inventory/reports/slow-moving") public Result<?> slowMoving(@RequestParam(defaultValue="90") int days) {return Result.success(reports.slowMoving(days));}
    @GetMapping("/admin/inventory/reports/turnover") public Result<?> turnover(@RequestParam OffsetDateTime from,@RequestParam OffsetDateTime to) {return Result.success(reports.turnover(from,to));}
    @GetMapping("/admin/inventory/reports/margin") public Result<?> margin(@RequestParam OffsetDateTime from,@RequestParam OffsetDateTime to) {return Result.success(reports.margin(from,to));}
    @GetMapping("/admin/purchasing/suppliers") public Result<?> suppliers() {return Result.success(purchasing.suppliers());}
    @GetMapping("/admin/purchasing/suppliers/{id}") public Result<?> supplier(@PathVariable String id) {return Result.success(purchasing.supplier(id));}
    @PostMapping("/admin/purchasing/suppliers") public Result<?> createSupplier(@Valid @RequestBody Supplier in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.supplier(null,in,actor));}
    @PutMapping("/admin/purchasing/suppliers/{id}") public Result<?> updateSupplier(@PathVariable String id,@Valid @RequestBody Supplier in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.supplier(id,in,actor));}
    @DeleteMapping("/admin/purchasing/suppliers/{id}") public Result<?> deleteSupplier(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.deleteSupplier(id,in,actor));}
    @GetMapping("/admin/purchasing/suppliers/{id}/stats") public Result<?> supplierStats(@PathVariable String id) {return Result.success(purchasing.stats(id));}
    @GetMapping("/admin/purchasing/supplier-items/{id}") public Result<?> supplierItems(@PathVariable String id) {return Result.success(purchasing.items(id));}
    @PutMapping("/admin/purchasing/supplier-items/{id}") public Result<?> supplierItem(@PathVariable String id,@Valid @RequestBody SupplierItem in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.item(id,in,actor));}
    @DeleteMapping("/admin/purchasing/supplier-items/{id}/{sku}") public Result<?> deleteItem(@PathVariable String id,@PathVariable String sku,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.deleteItem(id,sku,in,actor));}
    @GetMapping("/admin/purchasing/orders") public Result<?> orders() {return Result.success(purchasing.orders());}
    @GetMapping("/admin/purchasing/orders/{id}") public Result<?> order(@PathVariable String id) {return Result.success(purchasing.order(id));}
    @PostMapping("/admin/purchasing/orders") public Result<?> createOrder(@Valid @RequestBody Po in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.po(null,in,actor));}
    @PutMapping("/admin/purchasing/orders/{id}") public Result<?> updateOrder(@PathVariable String id,@Valid @RequestBody Po in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.po(id,in,actor));}
    @PostMapping("/admin/purchasing/orders/{id}/submit") public Result<?> ordersubmit(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.poCommand(id,"submit",in,actor));}
    @PostMapping("/admin/purchasing/orders/{id}/approve") public Result<?> orderapprove(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.poCommand(id,"approve",in,actor));}
    @PostMapping("/admin/purchasing/orders/{id}/cancel") public Result<?> ordercancel(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.poCommand(id,"cancel",in,actor));}
    @PostMapping("/admin/purchasing/orders/{id}/close") public Result<?> orderclose(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.poCommand(id,"close",in,actor));}
    @GetMapping("/admin/purchasing/order-history/{id}") public Result<?> orderHistory(@PathVariable String id) {return Result.success(purchasing.history(id));}
    @GetMapping("/admin/purchasing/open-lines") public Result<?> openLines() {return Result.success(purchasing.openLines());}
    @GetMapping("/admin/purchasing/receipts") public Result<?> receipts() {return Result.success(purchasing.receipts());}
    @GetMapping("/admin/purchasing/receipts/{id}") public Result<?> receipt(@PathVariable String id) {return Result.success(purchasing.receipt(id));}
    @PostMapping("/admin/purchasing/receipts") public Result<?> receive(@Valid @RequestBody Receipt in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.receive(in,actor));}
    @PostMapping("/admin/purchasing/returns") public Result<?> purchaseReturn(@Valid @RequestBody PurchaseReturn in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.purchaseReturn(in,actor));}
    @PostMapping("/admin/purchasing/payments") public Result<?> supplierPayment(@Valid @RequestBody SupplierPayment in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.payment(in,actor));}
    @GetMapping("/admin/purchasing/requests") public Result<?> requests() {return Result.success(purchasing.requests());}
    @PostMapping("/admin/purchasing/requests") public Result<?> request(@Valid @RequestBody Request in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.request(in,actor));}
    @PostMapping("/admin/purchasing/requests/{id}/reject") public Result<?> rejectRequest(@PathVariable String id,@Valid @RequestBody Command in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.reject(id,in,actor));}
    @PostMapping("/admin/purchasing/requests/{id}/convert") public Result<?> convertRequest(@PathVariable String id,@Valid @RequestBody Convert in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(purchasing.convert(id,in,actor));}
    @GetMapping("/admin/inventory/report-exports/{report}") public ResponseEntity<String> export(@PathVariable String report,@RequestParam(defaultValue="90") int days,@RequestParam(required=false) OffsetDateTime from,@RequestParam(required=false) OffsetDateTime to) {return FinanceController.csv(reports.export(report,days,from,to),"inventory-"+report+".csv");}
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ResponseEntity<Result<?>> duplicate() {return ResponseEntity.status(409).body(Result.error("代碼、品項或操作編號已存在，請重新核對"));}
}
