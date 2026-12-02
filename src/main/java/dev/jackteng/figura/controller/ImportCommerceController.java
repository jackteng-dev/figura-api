package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.ImportPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.time.OffsetDateTime;

@RestController @Validated
public class ImportCommerceController {
    private final ImportService imports;private final CommerceExportService exports;private final CommerceReportService reports;
    public ImportCommerceController(ImportService imports,CommerceExportService exports,CommerceReportService reports){this.imports=imports;this.exports=exports;this.reports=reports;}
    @GetMapping("/admin/imports") public Result<?> list(@RequestParam(defaultValue="1") int page){return Result.success(imports.list(page));}
    @PostMapping(value="/admin/imports",consumes="multipart/form-data")
    public Result<?> upload(@RequestParam MultipartFile file,@RequestParam String type,@RequestParam String requestId,@AuthenticationPrincipal CustomUserDetails actor) throws IOException {
        imports.gate();try(var stream=file.getInputStream()){return Result.success(imports.upload(type,requestId,file.getOriginalFilename(),ImportFiles.read(stream),actor));}
    }
    @GetMapping("/admin/imports/{id:[0-9a-f-]+}") public Result<?> detail(@PathVariable String id){return Result.success(imports.job(id));}
    @GetMapping("/admin/imports/{id:[0-9a-f-]+}/rows") public Result<?> rows(@PathVariable String id,@RequestParam(required=false) String status,@RequestParam(defaultValue="1") int page){return Result.success(imports.rows(id,status,page));}
    @PostMapping("/admin/imports/{id:[0-9a-f-]+}/confirm") public Result<?> confirm(@PathVariable String id,@Valid @RequestBody Confirm in,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(imports.confirm(id,in,actor));}
    @PostMapping("/admin/imports/{id:[0-9a-f-]+}/cancel") public Result<?> cancel(@PathVariable String id,@Valid @RequestBody Cancel in,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(imports.cancel(id,in,actor));}
    @GetMapping("/admin/imports/{id:[0-9a-f-]+}/errors.csv") public ResponseEntity<String> errors(@PathVariable String id){return FinanceController.csv(imports.errors(id),"import-errors.csv");}
    @GetMapping("/admin/imports/templates/{type}.csv") public ResponseEntity<String> template(@PathVariable String type){return FinanceController.csv(imports.template(type),"import-template.csv");}
    @GetMapping("/admin/exports/{kind}.csv") public ResponseEntity<String> export(@PathVariable String kind,@RequestParam(required=false) OffsetDateTime from,@RequestParam(required=false) OffsetDateTime to,@AuthenticationPrincipal CustomUserDetails actor){return FinanceController.csv(exports.export(kind,from,to,actor),"commerce-export.csv");}
    @GetMapping("/admin/reports/{name}") public Result<?> report(@PathVariable String name,@RequestParam OffsetDateTime from,@RequestParam OffsetDateTime to){return Result.success(reports.report(name,from,to));}
    @GetMapping("/admin/reports/{name}.csv") public ResponseEntity<String> reportCsv(@PathVariable String name,@RequestParam OffsetDateTime from,@RequestParam OffsetDateTime to,@AuthenticationPrincipal CustomUserDetails actor){return FinanceController.csv(exports.report(name,from,to,actor),"commerce-report.csv");}
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ResponseEntity<Result<?>> duplicate(){return ResponseEntity.status(409).body(Result.error("代碼或操作編號已存在，請重新核對"));}
}
