package dev.jackteng.figura.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * Keeps multipart parts in memory, including 15 MiB GLB files plus metadata.
 * so public image search never writes visitor images to the container temp directory.
 * Other upload services retain their own 5 MiB checks. Larger configured limits are preserved.
 */
@Configuration
@EnableConfigurationProperties(MultipartProperties.class)
public class MultipartMemoryConfig {
    @Bean
    public MultipartConfigElement multipartConfigElement(MultipartProperties properties) {
        // Other upload services retain their own 5 MiB checks.
        if(properties.getMaxFileSize().toBytes()<15728640)properties.setMaxFileSize(DataSize.ofBytes(15728640));
        if(properties.getMaxRequestSize().toBytes()<16777216)properties.setMaxRequestSize(DataSize.ofBytes(16777216));
        DataSize request = properties.getMaxRequestSize();
        if(properties.getFileSizeThreshold().toBytes()<request.toBytes())properties.setFileSizeThreshold(request);
        return properties.createMultipartConfig();
    }
}
