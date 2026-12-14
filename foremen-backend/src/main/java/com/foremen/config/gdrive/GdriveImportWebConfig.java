package com.foremen.config.gdrive;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import lombok.RequiredArgsConstructor;

/** FOR-05-04b (Requirement 3.3) — registers {@link GdriveImportLockInterceptor} on the API. */
@Configuration
@RequiredArgsConstructor
public class GdriveImportWebConfig implements WebMvcConfigurer {

    private final GdriveImportLockInterceptor lockInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(lockInterceptor).addPathPatterns("/api/**");
    }
}
