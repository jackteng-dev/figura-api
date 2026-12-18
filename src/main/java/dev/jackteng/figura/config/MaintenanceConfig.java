package dev.jackteng.figura.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Registers {@link MaintenanceFilter} on the application port, before Spring Security (order -100) and every other filter. */
@Configuration
public class MaintenanceConfig {
    @Bean public FilterRegistrationBean<MaintenanceFilter> maintenanceFilter(MaintenanceMode mode) {
        var r = new FilterRegistrationBean<>(new MaintenanceFilter(mode));
        r.setOrder(Ordered.HIGHEST_PRECEDENCE + 10); r.addUrlPatterns("/*"); r.setName("maintenanceFilter");
        return r;
    }
}
