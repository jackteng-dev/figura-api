package dev.jackteng.figura.config;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * Keeps multipart parts in memory (all uploads are already capped at 5 MB file / 6 MB request),
 * so public image search never writes visitor images to the container temp directory.
 * Replaces Boot's default element (threshold 0 B = always spill to disk); size limits still come from application.yml.
 */
@Configuration
@EnableConfigurationProperties(MultipartProperties.class)
public class MultipartMemoryConfig {
    @Bean
    public MultipartConfigElement multipartConfigElement(MultipartProperties properties) {
        DataSize request = properties.getMaxRequestSize();
        properties.setFileSizeThreshold(request != null && request.toBytes() > 0 ? request : DataSize.ofMegabytes(6));
        return properties.createMultipartConfig();
    }
}
