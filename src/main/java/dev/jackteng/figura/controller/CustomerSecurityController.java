package dev.jackteng.figura.controller;

import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.*;
import dev.jackteng.figura.utils.JwtUtil;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class CustomerSecurityController {
    private final CustomerMfaService mfa;private final CustomerAccountSecurityService security;private final CustomerSessionService sessions;
    public CustomerSecurityController(CustomerMfaService mfa,CustomerAccountSecurityService security,CustomerSessionService sessions){this.mfa=mfa;this.security=security;this.sessions=sessions;}
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");response.setHeader("Pragma","no-cache");}
    public interface StrictInput {
        @com.fasterxml.jackson.annotation.JsonAnySetter default void unknown(String name,Object value){throw new IllegalArgumentException("不支援的欄位");}
    }
    public record Setup(@NotBlank @Size(max=72) String password) implements StrictInput {@Override public String toString(){return "MfaSetup[hidden]";}}
    public record Enable(@NotBlank String requestId,@NotBlank @Size(max=36) String setupToken,@NotBlank @Size(max=20) String code) implements StrictInput {@Override public String toString(){return "MfaEnable[hidden]";}}
    public record Disable(@NotBlank String requestId,@NotBlank @Size(max=72) String password,@NotBlank @Size(max=20) String code) implements StrictInput {@Override public String toString(){return "MfaDisable[hidden]";}}
    public record Code(@NotBlank String requestId,@NotBlank @Size(max=20) String code) implements StrictInput {@Override public String toString(){return "MfaCode[hidden]";}}
    public record Login(@NotBlank @Size(max=36) String challenge,@NotBlank @Size(max=20) String code) implements StrictInput {@Override public String toString(){return "MfaLogin[hidden]";}}
    public record Command(@NotBlank String requestId) implements StrictInput {}
    private boolean mobile(HttpServletRequest request){return request.getServletPath().startsWith("/api/mobile/");}
    private CustomerAccountSecurityService.Current current(String owner,HttpServletRequest request){
        boolean mobile=mobile(request);String token=mobile?request.getHeader("Authorization").substring(7):JwtUtil.extractCookieToken(request,CustomerSessionService.ACCESS_COOKIE);
        return security.current(owner,sessions.sessionBinding(token,mobile));
    }
    @GetMapping({"/customer/security/mfa","/mobile/customer/security/mfa"})
    public Result<CustomerMfaService.Status> status(@AuthenticationPrincipal CustomerPrincipal c){return Result.success(mfa.status(c.id()));}
    @PostMapping({"/customer/security/mfa/setup","/mobile/customer/security/mfa/setup"})
    public Result<CustomerMfaService.Setup> setup(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Setup in){return Result.success(mfa.setup(c.id(),in.password()));}
    @PostMapping({"/customer/security/mfa/enable","/mobile/customer/security/mfa/enable"})
    public Result<CustomerMfaService.BackupCodes> enable(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Enable in){return Result.success(mfa.enable(c.id(),in.setupToken(),in.code(),in.requestId()));}
    @PostMapping({"/customer/security/mfa/disable","/mobile/customer/security/mfa/disable"})
    public Result<Void> disable(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Disable in){mfa.disable(c.id(),in.password(),in.code(),in.requestId());return Result.success();}
    @PostMapping({"/customer/security/mfa/backup-codes","/mobile/customer/security/mfa/backup-codes"})
    public Result<CustomerMfaService.BackupCodes> backup(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Code in){return Result.success(mfa.regenerate(c.id(),in.code(),in.requestId()));}
    @PostMapping({"/customer/auth/login/mfa","/mobile/customer/auth/login/mfa"})
    public Result<Object> login(@Valid @RequestBody Login in,HttpServletRequest request,HttpServletResponse response){return Result.success(sessions.loginMfa(in.challenge(),in.code(),mobile(request),response));}
    @GetMapping({"/customer/security/sessions","/mobile/customer/security/sessions"})
    public Result<?> list(@AuthenticationPrincipal CustomerPrincipal c,HttpServletRequest request){return Result.success(security.sessions(c.id(),current(c.id(),request)));}
    @DeleteMapping({"/customer/security/sessions/{realm}/{deviceId}","/mobile/customer/security/sessions/{realm}/{deviceId}"})
    public Result<Void> revoke(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String realm,@PathVariable String deviceId,@Valid @RequestBody Command in,HttpServletRequest request){security.revoke(c.id(),current(c.id(),request),realm,deviceId,in.requestId());return Result.success();}
    @PostMapping({"/customer/security/sessions/revoke-others","/mobile/customer/security/sessions/revoke-others"})
    public Result<Void> revokeOthers(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Command in,HttpServletRequest request){security.revokeOthers(c.id(),current(c.id(),request),in.requestId());return Result.success();}
    @GetMapping({"/customer/security/events","/mobile/customer/security/events"})
    public Result<?> events(@AuthenticationPrincipal CustomerPrincipal c){return Result.success(security.events(c.id()));}
}
