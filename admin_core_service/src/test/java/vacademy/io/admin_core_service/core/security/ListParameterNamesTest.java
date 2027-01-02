package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vacademy.io.common.auth.filter.ListParameterNameFilter;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What a rule reads from the request is what the handler behind it is given, however a client
 * writes the parameter's name. A small service with a real server: the shared filter, a security
 * chain, an interceptor that reads the request as the rules do, and a handler.
 */
class ListParameterNamesTest {

    private static ServletWebServerApplicationContext service;
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @SpringBootConfiguration
    @EnableWebSecurity
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class,
            MultipartAutoConfiguration.class, SecurityFilterAutoConfiguration.class})
    @Import(ListParameterNameFilter.class)
    static class SmallService implements WebMvcConfigurer {

        @Bean
        SecurityFilterChain chain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(all -> all.anyRequest().permitAll());
            http.addFilterBefore(new Reads("X-Chain"),
                    org.springframework.security.web.access.intercept.AuthorizationFilter.class);
            return http.build();
        }

        @Override
        public void addInterceptors(InterceptorRegistry registry) {
            registry.addInterceptor(new HandlerInterceptor() {
                @Override
                public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                    response.setHeader("X-Rule", request.getParameter("ids") + "/"
                            + Arrays.toString(request.getParameterValues("ids")));
                    response.setHeader("X-Sent", request.getParameterMap().keySet().toString());
                    return true;
                }
            });
        }

        @Bean
        Handler handler() {
            return new Handler();
        }
    }

    /** A filter inside the security chain that reads the parameter. */
    static class Reads extends OncePerRequestFilter {
        private final String header;

        Reads(String header) {
            this.header = header;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        jakarta.servlet.FilterChain chain) throws IOException, jakarta.servlet.ServletException {
            response.setHeader(header, String.valueOf(request.getParameter("ids")));
            chain.doFilter(request, response);
        }
    }

    @RestController
    static class Handler {
        @RequestMapping("/one")
        String one(@RequestParam(required = false) String ids) {
            return String.valueOf(ids);
        }

        @RequestMapping("/several")
        String several(@RequestParam(required = false) java.util.List<String> ids) {
            return String.valueOf(ids);
        }
    }

    @BeforeAll
    static void start() {
        service = (ServletWebServerApplicationContext) new SpringApplicationBuilder(SmallService.class)
                .properties("server.port=0", "spring.main.banner-mode=off", "spring.config.name=none")
                .run();
    }

    @AfterAll
    static void stop() {
        service.close();
    }

    private static HttpResponse<String> send(String method, String path, String contentType, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(
                "http://localhost:" + service.getWebServer().getPort() + path));
        if (contentType != null) {
            request.header("Content-Type", contentType);
        }
        return CLIENT.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String header(HttpResponse<String> answer, String name) {
        return answer.headers().firstValue(name).orElse("");
    }

    @ParameterizedTest(name = "?{0} is {1}")
    @DisplayName("a parameter in the address: the rule, the security chain and the handler see one value")
    @CsvSource({
            "ids=a, a", "ids%5B%5D=a, a", "ids%5b%5d=a, a", "id%73%5B%5D=a, a",
            "ids=a&ids%5B%5D=b, a", "ids%5B%5D=b&ids=a, a",
            "ids%5B%5D%5B%5D=a, null", "ids%5B0%5D=a, null", "other=a, null", "ids%5B%5D=, ''"})
    void address(String query, String value) throws Exception {
        HttpResponse<String> answer = send("GET", "/one?" + query, null, null);
        assertEquals(200, answer.statusCode());
        assertEquals(value, answer.body());
        assertEquals(value + "/" + ("null".equals(value) ? "null" : "[" + value + "]"), header(answer, "X-Rule"));
        assertEquals(value, header(answer, "X-Chain"));
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("a parameter in a form body, for every verb that carries one")
    @CsvSource({"POST", "PUT", "PATCH", "DELETE"})
    void formBody(String method) throws Exception {
        for (String name : new String[] {"ids", "ids%5B%5D"}) {
            HttpResponse<String> answer = send(method, "/one", "application/x-www-form-urlencoded", name + "=a");
            assertEquals("a", answer.body(), name);
            assertEquals("a/[a]", header(answer, "X-Rule"), name);
        }
    }

    @Test
    @DisplayName("a parameter among the parts of an upload")
    void multipart() throws Exception {
        for (String name : new String[] {"ids", "ids[]"}) {
            HttpResponse<String> answer = send("POST", "/one", "multipart/form-data; boundary=x",
                    "--x\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\na\r\n--x--\r\n");
            assertEquals("a", answer.body(), name);
            assertEquals("a/[a]", header(answer, "X-Rule"), name);
        }
    }

    @Test
    @DisplayName("a list keeps all its values, and the names stay as they were sent")
    void several() throws Exception {
        HttpResponse<String> answer = send("GET", "/several?ids%5B%5D=a&ids%5B%5D=b", null, null);
        assertEquals("[a, b]", answer.body());
        assertEquals("a/[a, b]", header(answer, "X-Rule"));
        assertEquals("[ids[]]", header(answer, "X-Sent"));
    }
}
