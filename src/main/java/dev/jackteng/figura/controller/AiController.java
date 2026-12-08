package dev.jackteng.figura.controller;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class AiController {
    public record Ask(String question){@JsonAnySetter public void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}@Override public String toString(){return "AiAsk[hidden]";}}
    public record Draft(String requestId,String productId,String notes){@JsonAnySetter public void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}@Override public String toString(){return "AiDraft[hidden]";}}
    public record OpsQuestion(String requestId,String question){@JsonAnySetter public void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}@Override public String toString(){return "AiOpsQuestion[hidden]";}}
    private final AiPublicService publicAi;private final AiAdminService admin;private final AiRateLimiter limiter;
    public AiController(AiPublicService publicAi,AiAdminService admin,AiRateLimiter limiter){this.publicAi=publicAi;this.admin=admin;this.limiter=limiter;}
    @GetMapping({"/catalog/semantic-search","/mobile/catalog/semantic-search"}) public Result<?> semantic(@RequestParam String q,@RequestParam(defaultValue="20") int limit,HttpServletRequest request){if(!limiter.tryTake("semantic",dev.jackteng.figura.utils.ClientIp.of(request)))return Result.success(publicAi.keywordOnly(q,limit,"RATE_LIMITED"));return Result.success(publicAi.semantic(q,limit));}
    @PostMapping({"/support/ai/ask","/mobile/support/ai/ask"}) public Result<?> ask(@RequestBody Ask input,@AuthenticationPrincipal CustomerPrincipal customer,HttpServletRequest request){limiter.check("support",dev.jackteng.figura.utils.ClientIp.of(request),customer==null?null:customer.id());return Result.success(publicAi.ask(input.question()));}
    @PostMapping(value={"/catalog/image-search","/mobile/catalog/image-search"},consumes="multipart/form-data") public Result<?> image(@RequestPart("file") MultipartFile file,HttpServletRequest request){limiter.check("image",dev.jackteng.figura.utils.ClientIp.of(request),null);return Result.success(publicAi.imageSearch(file));}
    @GetMapping("/admin/ai/status") public Result<?> status(@AuthenticationPrincipal CustomUserDetails actor){return Result.success(admin.status(actor));}
    @PostMapping("/admin/ai/product-drafts") public Result<?> create(@RequestBody Draft input,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(admin.createDraft(actor,input.requestId(),input.productId(),input.notes()));}
    @GetMapping("/admin/ai/product-drafts") public Result<?> list(@RequestParam(required=false) String productId,@RequestParam(defaultValue="1") int page,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(admin.drafts(actor,productId,page));}
    @PostMapping("/admin/ai/ops-questions") public Result<?> ops(@RequestBody OpsQuestion input,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(admin.question(actor,input.requestId(),input.question()));}
}
