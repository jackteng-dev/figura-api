package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.OidcPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import dev.jackteng.figura.utils.JwtUtil;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
public class OidcController {
    private final OidcService service;private final CustomerSessionService sessions;
    public OidcController(OidcService service,CustomerSessionService sessions){this.service=service;this.sessions=sessions;}
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");response.setHeader("Pragma","no-cache");response.setHeader("Referrer-Policy","no-referrer");}
    private boolean mobile(HttpServletRequest request){return request.getServletPath().startsWith("/api/mobile/");}
    private String binding(HttpServletRequest request,CustomerPrincipal c){
        if(c==null)return null;boolean mobile=mobile(request);String token=mobile?request.getHeader("Authorization").substring(7):JwtUtil.extractCookieToken(request,CustomerSessionService.ACCESS_COOKIE);
        return sessions.sessionBinding(token,mobile);
    }
    @GetMapping({"/customer/auth/oidc/providers","/mobile/customer/auth/oidc/providers"})
    public Result<List<String>> providers(HttpServletRequest request){return Result.success(service.providers(mobile(request)));}
    @PostMapping({"/customer/auth/oidc/{provider}/start","/mobile/customer/auth/oidc/{provider}/start"})
    public Result<Map<String,String>> start(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String provider,@Valid @RequestBody Start in,HttpServletRequest request,HttpServletResponse response){return Result.success(service.start(provider,in,mobile(request),c==null?null:c.id(),binding(request,c),dev.jackteng.figura.utils.ClientIp.of(request),response));}
    @GetMapping("/customer/auth/oidc/{provider}/callback")
    public Result<OidcService.CallbackResult> callback(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String provider,@RequestParam String state,@RequestParam String code,HttpServletRequest request,HttpServletResponse response){return Result.success(service.callback(provider,state,code,null,JwtUtil.extractCookieToken(request,OidcService.FLOW_COOKIE),false,c==null?null:c.id(),dev.jackteng.figura.utils.ClientIp.of(request),response));}
    @PostMapping("/mobile/customer/auth/oidc/{provider}/callback")
    public Result<OidcService.CallbackResult> mobileCallback(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String provider,@Valid @RequestBody Callback in,HttpServletRequest request,HttpServletResponse response){return Result.success(service.callback(provider,in.state,in.code,in.codeVerifier,null,true,c==null?null:c.id(),dev.jackteng.figura.utils.ClientIp.of(request),response));}
    @PostMapping({"/customer/auth/reauth","/mobile/customer/auth/reauth"})
    public Result<Void> reauth(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Reauth in,HttpServletRequest request){service.reauth(c.id(),binding(request,c),in.password);return Result.success();}
    @GetMapping({"/customer/identities","/mobile/customer/identities"})
    public Result<List<Map<String,Object>>> identities(@AuthenticationPrincipal CustomerPrincipal c){return Result.success(service.identities(c.id()));}
    @DeleteMapping({"/customer/identities/{provider}","/mobile/customer/identities/{provider}"})
    public Result<Void> unlink(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String provider,HttpServletRequest request){service.unlink(c.id(),provider,binding(request,c),dev.jackteng.figura.utils.ClientIp.of(request));return Result.success();}
    @GetMapping("/admin/customers/{customer}/identities")
    public Result<List<Map<String,Object>>> staff(@AuthenticationPrincipal CustomUserDetails actor,@PathVariable String customer){return Result.success(service.staffIdentities(actor,customer));}
}
