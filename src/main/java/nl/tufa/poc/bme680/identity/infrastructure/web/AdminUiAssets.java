package nl.tufa.poc.bme680.identity.infrastructure.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class AdminUiAssets implements WebMvcConfigurer {
	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/admin/ui/assets/**", "/dashboard/assets/**").addResourceLocations("classpath:/static/admin/",
				"classpath:/META-INF/resources/webjars/htmx.org/2.0.8/dist/");
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
				response.setHeader("Cache-Control", "no-store");
				response.setHeader("Vary", "HX-Request");
				return true;
			}
		}).addPathPatterns("/admin/ui", "/admin/ui/**", "/dashboard", "/dashboard/**");
	}
}
