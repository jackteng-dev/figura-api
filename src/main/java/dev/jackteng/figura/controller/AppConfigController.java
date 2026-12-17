package dev.jackteng.figura.controller;

import dev.jackteng.figura.config.AppVersionPolicy;
import dev.jackteng.figura.pojo.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Item I: public App settings (minimum supported build, optional download page). No credentials, no personal data. */
@RestController
public class AppConfigController {
    private final AppVersionPolicy policy;
    public AppConfigController(AppVersionPolicy policy) { this.policy = policy; }
    @GetMapping("/mobile/app-config") public Result<Map<String, Object>> config() { return Result.success(policy.config()); }
}
