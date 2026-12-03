package com.talisik.reserba.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.talisik.reserba.security.AuthInterceptor;
import com.talisik.reserba.security.FirestoreSyncInterceptor;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final AuthInterceptor auth;
    private final FirestoreSyncInterceptor firestoreSync;
    private final String[] allowedOrigins;

    public WebConfig(AuthInterceptor auth, FirestoreSyncInterceptor firestoreSync,
                     @Value("${reserba.allowed-origins:http://localhost:5173}") String[] allowedOrigins) {
        this.auth = auth;
        this.firestoreSync = firestoreSync;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(firestoreSync)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/health", "/api/health/**");
        registry.addInterceptor(auth)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/auth/login", "/api/auth/register", "/api/health", "/api/health/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*");
    }
}
