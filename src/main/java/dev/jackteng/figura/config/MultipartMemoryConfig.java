package dev.jackteng.figura.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Container ceiling for model uploads. MultipartRequestLimitFilter applies route limits
 * before security or parsing; keep the configured 5/6 MiB defaults unchanged.
 */
@Configuration
@EnableConfigurationProperties(MultipartProperties.class)
public class MultipartMemoryConfig {
    @Bean
    public MultipartConfigElement multipartConfigElement(MultipartProperties properties) {
        long file=properties.getMaxFileSize().toBytes(),request=properties.getMaxRequestSize().toBytes();
        if(file<0||request<0)throw new IllegalArgumentException("Multipart limits must be bounded to guarantee in-memory parsing");
        file=Math.max(file,15L*1048576);request=Math.max(request,16L*1048576);
        long threshold=Math.max(properties.getFileSizeThreshold().toBytes(),request);
        if(threshold>Integer.MAX_VALUE)throw new IllegalArgumentException("Multipart memory threshold exceeds servlet capacity");
        return new MultipartConfigElement(properties.getLocation(),file,request,(int)threshold);
    }
}
