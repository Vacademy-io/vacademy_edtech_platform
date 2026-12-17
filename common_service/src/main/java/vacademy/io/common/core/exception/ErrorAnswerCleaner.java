package vacademy.io.common.core.exception;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * {@link GlobalExceptionHandler} cleans the text of exceptions that reach it. Some controllers
 * catch the exception and put its message in their own 4xx/5xx answer; this applies the same rule
 * ({@link ClientErrorText}) to those. Messages written for people pass through unchanged, and
 * successful answers are never touched.
 */
@ControllerAdvice
public class ErrorAnswerCleaner implements ResponseBodyAdvice<Object> {

    private static final Set<String> TEXT_FIELDS = Set.of("error", "message", "detail", "details", "reason");

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(response instanceof ServletServerHttpResponse servlet) || servlet.getServletResponse().getStatus() < 400) {
            return body;
        }
        return clean(body);
    }

    static Object clean(Object body) {
        if (body instanceof String text) {
            return ClientErrorText.of(text);
        }
        if (!(body instanceof Map<?, ?> map)) {
            return body;
        }
        Map<Object, Object> cleaned = null;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() instanceof String key && TEXT_FIELDS.contains(key) && entry.getValue() instanceof String text) {
                String safe = ClientErrorText.of(text);
                if (!text.equals(safe)) {
                    if (cleaned == null) {
                        cleaned = new LinkedHashMap<>(map);
                    }
                    cleaned.put(key, safe);
                }
            }
        }
        return cleaned == null ? body : cleaned;
    }
}
