package vacademy.io.auth_service.feature.second_step.controller;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vacademy.io.auth_service.feature.second_step.service.SignInStepRefusedException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Answers a second-step refusal with {code, message}, wherever it is thrown. Handles nothing else. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SignInStepExceptionAdvice {

    @ExceptionHandler(SignInStepRefusedException.class)
    public ResponseEntity<Map<String, Object>> refused(SignInStepRefusedException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", e.getCode());
        body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }
}
