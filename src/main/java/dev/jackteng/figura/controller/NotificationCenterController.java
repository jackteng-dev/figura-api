package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.NotificationCenterPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.NotificationCenterService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
public class NotificationCenterController {
    private final NotificationCenterService service;
    public NotificationCenterController(NotificationCenterService service){this.service=service;}
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");}
    @GetMapping({"/customer/notifications/unread-count","/mobile/customer/notifications/unread-count"})
    public Result<Map<String,Long>> unread(@AuthenticationPrincipal CustomerPrincipal c){return Result.success(Map.of("unread",service.unread(c.id())));}
    @PostMapping({"/customer/notifications/read-all","/mobile/customer/notifications/read-all"})
    public Result<dev.jackteng.figura.dto.EngagementPayloads.ReadResult> readAll(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody ReadAll in){return Result.success(service.readAll(c.id(),in));}
    @GetMapping({"/customer/push-devices","/mobile/customer/push-devices"})
    public Result<List<DeviceView>> devices(@AuthenticationPrincipal CustomerPrincipal c){return Result.success(service.devices(c.id()));}
    @PostMapping({"/customer/push-devices","/mobile/customer/push-devices"})
    public Result<DeviceView> register(@AuthenticationPrincipal CustomerPrincipal c,@Valid @RequestBody Device in){return Result.success(service.register(c.id(),in));}
    @DeleteMapping({"/customer/push-devices/{id}","/mobile/customer/push-devices/{id}"})
    public Result<Void> unregister(@AuthenticationPrincipal CustomerPrincipal c,@PathVariable String id){service.unregister(c.id(),id);return Result.success();}
    @GetMapping({"/customer/push/config","/mobile/customer/push/config"})
    public Result<Map<String,Object>> config(){return Result.success(service.pushConfig());}
    @GetMapping("/admin/push-deliveries")
    public Result<List<Map<String,Object>>> deliveries(@AuthenticationPrincipal CustomUserDetails actor,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize){return Result.success(service.deliveries(actor,page,pageSize));}
}
