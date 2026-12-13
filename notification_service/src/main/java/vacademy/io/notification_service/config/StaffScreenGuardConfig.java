package vacademy.io.notification_service.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class StaffScreenGuardConfig implements WebMvcConfigurer {

    private final StaffScreenGuard staffScreenGuard;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(staffScreenGuard).addPathPatterns(StaffScreenGuard.PATHS);
    }
}
