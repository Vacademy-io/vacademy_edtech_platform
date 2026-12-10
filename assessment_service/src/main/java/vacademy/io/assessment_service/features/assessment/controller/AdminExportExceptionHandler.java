package vacademy.io.assessment_service.features.assessment.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vacademy.io.common.core.exception.ErrorInfo;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Date;

/**
 * Makes a failed export say why it failed.
 *
 * <p>The export endpoints are called with {@code Accept: application/pdf}. When one
 * throws, the global handler answers with a JSON body, which that Accept header
 * cannot receive, so Spring gives up writing it and re-dispatches to the secured
 * {@code /error} page. The caller then sees "ACCESS_DENIED ... path /error" and
 * nothing about the real reason (credits, no submission, analysis still running).
 *
 * <p>Setting the JSON content type on the response explicitly skips that
 * negotiation, so the real message reaches the dialog. Status codes and the
 * {@link ErrorInfo} shape match {@code GlobalExceptionHandler}, so no client
 * that already reads those changes behaviour.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = AdminExportController.class)
public class AdminExportExceptionHandler {

    @ExceptionHandler(VacademyException.class)
    public ResponseEntity<ErrorInfo> vacademy(HttpServletRequest req, VacademyException ex) {
        if (ex.getStatus().is4xxClientError()) {
            log.info("[export] refused ({}): {}", ex.getStatus().value(), ex.getMessage());
        } else {
            log.warn("[export] failed ({}): {}", ex.getStatus().value(), ex.getMessage());
        }
        return json(ex.getStatus(), req, ex.getLocalizedMessage(), String.valueOf(ex.getStatus()));
    }

    private static ResponseEntity<ErrorInfo> json(HttpStatus status, HttpServletRequest req,
                                                  String message, String code) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorInfo(req.getRequestURL().toString(), message, code, new Date()));
    }
}
