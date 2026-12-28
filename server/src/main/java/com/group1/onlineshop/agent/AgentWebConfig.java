package com.group1.onlineshop.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 注册 Agent+ 鉴权拦截器与幂等过滤器，只作用于 Agent+ 路径，不改原有 Web 接口。 */
@Configuration
public class AgentWebConfig implements WebMvcConfigurer {

    private final AgentAuthInterceptor authInterceptor;

    public AgentWebConfig(AgentAuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/agent/**", "/carts", "/carts/**",
                        "/checkout_sessions", "/checkout_sessions/**");
    }

    @Bean
    public AgentIdempotencyFilter agentIdempotencyFilter(
            @Value("${app.agent.api-key:}") String apiKey,
            @Value("${app.agent.api-version:2026-11-19}") String apiVersion,
            ObjectMapper objectMapper) {
        return new AgentIdempotencyFilter(apiKey, apiVersion, objectMapper);
    }

    @Bean
    public FilterRegistrationBean<AgentIdempotencyFilter> agentIdempotencyFilterRegistration(
            AgentIdempotencyFilter filter) {
        FilterRegistrationBean<AgentIdempotencyFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.addUrlPatterns("/api/agent/*", "/carts", "/carts/*",
                "/checkout_sessions", "/checkout_sessions/*");
        return registration;
    }
}
