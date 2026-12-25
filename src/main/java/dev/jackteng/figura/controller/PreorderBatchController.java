package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.PreorderPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.PreorderBatchService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class PreorderBatchController {
    private final PreorderBatchService batches;
    public PreorderBatchController(PreorderBatchService batches){this.batches=batches;}
    @GetMapping("/admin/preorders") public Result<?> list(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize){return Result.success(batches.list(page,pageSize));}
    @GetMapping("/admin/preorders/{id}") public Result<?> detail(@PathVariable String id){return Result.success(batches.detail(id));}
    @PostMapping("/admin/preorders") public ResponseEntity<Result<Applied>> create(@Valid @RequestBody Write input,@AuthenticationPrincipal CustomUserDetails actor){return applied(batches.save(null,input,actor));}
    @PutMapping("/admin/preorders/{id}") public ResponseEntity<Result<Applied>> update(@PathVariable String id,@Valid @RequestBody Write input,@AuthenticationPrincipal CustomUserDetails actor){return applied(batches.save(id,input,actor));}
    @PostMapping("/admin/preorders/{id}/open") public ResponseEntity<Result<Applied>> open(@PathVariable String id,@Valid @RequestBody Command input,@AuthenticationPrincipal CustomUserDetails actor){return applied(batches.command(id,"OPEN",input,actor));}
    @PostMapping("/admin/preorders/{id}/close") public ResponseEntity<Result<Applied>> close(@PathVariable String id,@Valid @RequestBody Command input,@AuthenticationPrincipal CustomUserDetails actor){return applied(batches.command(id,"CLOSE",input,actor));}
    @PostMapping("/admin/preorders/{id}/schedule") public ResponseEntity<Result<ScheduleApplied>> schedule(@PathVariable String id,@Valid @RequestBody Schedule input,@AuthenticationPrincipal CustomUserDetails actor){var r=batches.schedule(id,input,actor);return ResponseEntity.status(r.replayed()?200:201).body(Result.success(r));}
    @PostMapping("/admin/preorders/{id}/balance-call") public ResponseEntity<Result<ScheduleApplied>> balanceCall(@PathVariable String id,@Valid @RequestBody BalanceCall input,@AuthenticationPrincipal CustomUserDetails actor){var r=batches.balanceCall(id,input,actor);return ResponseEntity.status(r.replayed()?200:201).body(Result.success(r));}
    @GetMapping("/catalog/preorders")
    public ResponseEntity<Result<?>> publicList(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="12") int pageSize, @RequestParam(defaultValue="false") boolean storefront,
            @RequestParam(defaultValue="all") String tab, @RequestParam(defaultValue="deadline") String sort,
            @RequestParam(defaultValue="") String brand, @RequestParam(defaultValue="") String work,
            @RequestParam(required=false) Integer min, @RequestParam(required=false) Integer max) {
        Object result = storefront ? batches.storefront(page, pageSize, tab, sort, brand, work, min, max)
                                   : batches.publicList(page, pageSize);
        return ResponseEntity.ok().header("Cache-Control","no-store").body(Result.success(result));
    }
    @GetMapping("/catalog/preorders/{id}") public ResponseEntity<Result<?>> publicDetail(@PathVariable String id){return ResponseEntity.ok().header("Cache-Control","no-store").body(Result.success(batches.publicDetail(id)));}
    private ResponseEntity<Result<Applied>> applied(Applied value){return ResponseEntity.status(value.replayed()?200:201).body(Result.success(value));}
}
