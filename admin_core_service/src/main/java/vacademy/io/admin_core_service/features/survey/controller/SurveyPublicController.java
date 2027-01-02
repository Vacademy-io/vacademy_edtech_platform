package vacademy.io.admin_core_service.features.survey.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.catalog_api.auth.CatalogApiAuth;
import vacademy.io.admin_core_service.features.commerce.otp.CommerceRateLimiter;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.RespondentSurvey;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SubmitRequest;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SubmitResponse;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;
import vacademy.io.admin_core_service.features.survey.service.SurveyRespondentService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;

/**
 * A survey opened by its public link, without signing in. The link is a random token; a survey
 * answers here only while it is published, inside its dates and opened to the public. Nobody is
 * identified from the request: a named survey asks for name, email and phone as questions, and an
 * anonymous one stores nothing about the respondent.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/survey")
@RequiredArgsConstructor
public class SurveyPublicController {

    private static final Duration WINDOW = Duration.ofHours(1);
    private static final int SUBMITS_PER_ADDRESS = 30;

    private final SurveyRespondentService service;
    private final CommerceRateLimiter rateLimiter;

    @GetMapping("/{slug}")
    public ResponseEntity<RespondentSurvey> get(@PathVariable("slug") String slug) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.forPublic(slug));
    }

    @PostMapping("/{slug}/submit")
    public ResponseEntity<SubmitResponse> submit(@PathVariable("slug") String slug,
                                                 @RequestBody SubmitRequest body,
                                                 HttpServletRequest http) {
        Survey s = service.openPublic(slug);
        if (!rateLimiter.allow(s.getInstituteId(), "survey-submit", address(http), WINDOW, SUBMITS_PER_ADDRESS)) {
            throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS, "Too many submissions. Try again later.");
        }
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(service.submitPublic(slug, body));
    }

    /**
     * The visitor's address for the per-address limit, by the platform's rule for open endpoints
     * ({@link CatalogApiAuth#networkClientIp}): CF-Connecting-IP, else the first X-Forwarded-For hop,
     * else the socket peer. The first X-Forwarded-For hop alone can be the Cloudflare edge, which
     * would put every respondent into one bucket.
     */
    private static String address(HttpServletRequest http) {
        String ip = CatalogApiAuth.networkClientIp(http);
        return ip != null ? ip : http.getRemoteAddr();
    }
}
