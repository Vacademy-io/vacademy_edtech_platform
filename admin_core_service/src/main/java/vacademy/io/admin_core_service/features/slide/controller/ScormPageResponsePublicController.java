package vacademy.io.admin_core_service.features.slide.controller;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.catalog_api.auth.CatalogApiAuth;
import vacademy.io.admin_core_service.features.commerce.otp.CommerceRateLimiter;
import vacademy.io.admin_core_service.features.slide.dto.ScormPageResponseDTO;
import vacademy.io.admin_core_service.features.slide.service.ScormPageResponseService;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.util.Map;

/**
 * A website page saving a visitor's answers to the SCORM package of a scormViewer section, while
 * the visitor works through it. No sign-in: the page and the package must be one the institute
 * opened (saveResponses on, checked against the site JSON), and each address is limited per hour.
 */
@RestController
@RequestMapping("/admin-core-service/open/v1/scorm-page-response")
@RequiredArgsConstructor
public class ScormPageResponsePublicController {

    private static final Duration WINDOW = Duration.ofHours(1);
    /**
     * New visits per address and hour. A class or a workshop on one network shares an address,
     * so this is well above one person's use.
     */
    static final int NEW_VISITS_PER_ADDRESS = 300;
    /** Saves per address and hour: a visit saves again after each answer the package commits. */
    static final int SAVES_PER_ADDRESS = 6000;

    private final ScormPageResponseService service;
    private final CommerceRateLimiter rateLimiter;

    @PostMapping("/save")
    public ResponseEntity<Map<String, Object>> save(@RequestBody ScormPageResponseDTO.SaveRequest body,
                                                    HttpServletRequest http) {
        ScormPageResponseService.Visit visit = service.validate(body);
        String catalogueId = service.requireSavingPage(visit.instituteId(), visit.catalogueTag(), visit.launchUrl());
        String address = address(http);
        if (!rateLimiter.allow(visit.instituteId(), "scorm-page-save", address, WINDOW, SAVES_PER_ADDRESS)
                || (service.isNewVisit(visit.visitId())
                && !rateLimiter.allow(visit.instituteId(), "scorm-page-visit", address, WINDOW,
                NEW_VISITS_PER_ADDRESS))) {
            throw new VacademyException(HttpStatus.TOO_MANY_REQUESTS, "Too many answers from this network. Try again later.");
        }
        service.save(visit, catalogueId);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("saved", true));
    }

    /** The visitor's address by the platform's rule for open endpoints ({@link CatalogApiAuth#networkClientIp}). */
    private static String address(HttpServletRequest http) {
        String ip = CatalogApiAuth.networkClientIp(http);
        return ip != null ? ip : http.getRemoteAddr();
    }
}
