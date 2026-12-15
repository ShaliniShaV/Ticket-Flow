package com.autoassign.config;

import com.autoassign.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Simple session login check (no Spring Security): everything except /login and /css needs a logged-in user. */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws Exception {
                if (request.getSession().getAttribute(AuthService.SESSION_KEY) != null) return true;
                response.sendRedirect("/login");
                return false;
            }
        }).addPathPatterns("/**").excludePathPatterns("/login", "/css/**", "/error", "/favicon.ico");
    }
}
