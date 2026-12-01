package dev.jackteng.figura.controller;

import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.PrivacyService;
import dev.jackteng.figura.service.RiskService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Commerce V3 P11 Part B (§11.5 privacy, §11.6 risk). Owner ids come only from the authenticated principal. */
@RestController
public class PrivacyRiskController {
    private final PrivacyService privacy;private final RiskService risk;
    public PrivacyRiskController(PrivacyService privacy,RiskService risk){this.privacy=privacy;this.risk=risk;}
    public interface Strict {@com.fasterxml.jackson.annotation.JsonAnySetter default void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}}
    static final String UUID="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    public record ConsentWrite(@NotNull @Pattern(regexp=UUID) String requestId,@NotNull Boolean marketingEmail,@NotNull Boolean marketingPush) implements Strict {}
    public record PasswordCommand(@NotNull @Pattern(regexp=UUID) String requestId,@NotBlank @Size(max=72) String password) implements Strict {@Override public String toString(){return "PasswordCommand[hidden]";}}
    public record DeletionWrite(@NotNull @Pattern(regexp=UUID) String requestId,@NotBlank @Size(max=72) String password,@Size(max=500) String reason) implements Strict {@Override public String toString(){return "DeletionWrite[hidden]";}}
    public record Command(@NotNull @Pattern(regexp=UUID) String requestId) implements Strict {}
    public record ReviewWrite(@NotNull @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,@Size(max=2000) String note,Boolean confirm) implements Strict {}
    public record RuleWrite(@NotNull @Pattern(regexp=UUID) String requestId,@Min(1) Integer expectedVersion,@NotBlank String type,@NotNull Map<String,Object> params,@NotBlank String action,@NotBlank @Size(max=200) String publicMessage,Boolean enabled) implements Strict {}
    public record EventReview(@NotNull @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,@Size(max=2000) String note) implements Strict {}
    private static String source(HttpServletRequest r){return r.getServletPath().startsWith("/api/mobile/")?"APP":"WEB";}
    private static void noStore(HttpServletResponse r){r.setHeader("Cache-Control","no-store");r.setHeader("Pragma","no-cache");}

    // customer
    @GetMapping({"/customer/privacy/consents","/mobile/customer/privacy/consents"})
    public Result<?> consent(@AuthenticationPrincipal CustomerPrincipal c,HttpServletResponse res){noStore(res);return Result.success(privacy.consent(c.id()));}
    @PutMapping({"/customer/privacy/consents","/mobile/customer/privacy/consents"})
    public Result<?> saveConsent(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody ConsentWrite in,HttpServletRequest req,HttpServletResponse res){noStore(res);return Result.success(privacy.saveConsent(c.id(),in.requestId(),in.marketingEmail(),in.marketingPush(),source(req)));}
    @GetMapping({"/customer/privacy/exports","/mobile/customer/privacy/exports"})
    public Result<?> exports(@AuthenticationPrincipal CustomerPrincipal c,HttpServletResponse res){noStore(res);return Result.success(privacy.exports(c.id()));}
    @PostMapping({"/customer/privacy/exports","/mobile/customer/privacy/exports"})
    public Result<?> export(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody PasswordCommand in,HttpServletResponse res){noStore(res);return Result.success(privacy.export(c.id(),in.requestId(),in.password()));}
    @GetMapping({"/customer/privacy/exports/{id}/download","/mobile/customer/privacy/exports/{id}/download"})
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String id){
        byte[] body=privacy.download(c.id(),id).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename("figura-personal-data-"+id.substring(0,8)+".json").build().toString())
            .header("X-Content-Type-Options","nosniff").body(body);
    }
    @GetMapping({"/customer/privacy/deletion-requests","/mobile/customer/privacy/deletion-requests"})
    public Result<?> deletions(@AuthenticationPrincipal CustomerPrincipal c,HttpServletResponse res){noStore(res);return Result.success(privacy.deletions(c.id()));}
    @PostMapping({"/customer/privacy/deletion-requests","/mobile/customer/privacy/deletion-requests"})
    public Result<?> requestDeletion(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody DeletionWrite in,HttpServletResponse res){noStore(res);return Result.success(privacy.requestDeletion(c.id(),in.requestId(),in.password(),in.reason()));}
    @PostMapping({"/customer/privacy/deletion-requests/{id}/cancel","/mobile/customer/privacy/deletion-requests/{id}/cancel"})
    public Result<?> cancelDeletion(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String id,@Valid @RequestBody Command in,HttpServletResponse res){noStore(res);return Result.success(privacy.cancelDeletion(c.id(),id,in.requestId()));}

    // staff: privacy
    @GetMapping("/admin/privacy/deletion-requests")
    public Result<?> adminDeletions(@RequestParam(required=false) String status,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(privacy.adminList(status,page,pageSize,actor));}
    @GetMapping("/admin/privacy/deletion-requests/{id}")
    public Result<?> adminDeletion(@PathVariable String id,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(privacy.adminDetail(id,actor));}
    @PostMapping("/admin/privacy/deletion-requests/{id}/{action}")
    public Result<?> reviewDeletion(@PathVariable String id,@PathVariable String action,@Valid @RequestBody ReviewWrite in,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(privacy.review(id,action,new PrivacyService.Review(in.requestId(),in.expectedVersion(),in.note(),in.confirm()),actor));}

    // staff: risk
    @GetMapping("/admin/risk/rules")
    public Result<?> rules(@AuthenticationPrincipal CustomUserDetails actor){return Result.success(risk.rules(actor));}
    @PostMapping("/admin/risk/rules")
    public Result<?> createRule(@Valid @RequestBody RuleWrite in,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(risk.create(new RiskService.RuleWrite(in.requestId(),null,in.type(),in.params(),in.action(),in.publicMessage(),in.enabled()),actor));}
    @PutMapping("/admin/risk/rules/{id}")
    public Result<?> updateRule(@PathVariable String id,@Valid @RequestBody RuleWrite in,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(risk.update(id,new RiskService.RuleWrite(in.requestId(),in.expectedVersion(),in.type(),in.params(),in.action(),in.publicMessage(),in.enabled()),actor));}
    @GetMapping("/admin/risk/events")
    public Result<?> events(@RequestParam(required=false) String status,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(risk.events(status,page,pageSize,actor));}
    @PostMapping("/admin/risk/events/{id}/{action}")
    public Result<?> reviewEvent(@PathVariable String id,@PathVariable String action,@Valid @RequestBody EventReview in,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(risk.review(id,action.toUpperCase(java.util.Locale.ROOT),new RiskService.Review(in.requestId(),in.expectedVersion(),in.note()),actor));}
}
