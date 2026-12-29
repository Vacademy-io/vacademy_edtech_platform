package vacademy.io.admin_core_service.features.live_class_api;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.admin_core_service.features.institute_api.service.InstituteApiKeyService;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * Public Recordings API, for an institute's own systems to list and play the recordings of its
 * live classes, whichever platform they were held on. Clients call it as
 * https://api.vacademy.ai/live-classes/v1/… (vacademy_devops/vacademy-live-classes-api-ingress.yaml).
 *
 * <pre>
 * GET /admin-core-service/open/live-classes/v1/recordings?from=&amp;to=&amp;session_id=&amp;batch_id=&amp;provider=&amp;page=0&amp;page_size=50
 * GET /admin-core-service/open/live-classes/v1/recordings/{recording_id}        (with a fresh link)
 * GET /admin-core-service/open/live-classes/v1/classes/{class_id}/recordings    (with fresh links)
 * X-API-Key: vak_class_…   (Settings → Integrations → Recordings API)
 * </pre>
 *
 * Read-only. The institute always comes from the key ({@link LiveClassApiAuth}). The learner
 * portal's rules on who may see a recording do not apply here: the caller is the institute, and
 * decides that in its own system. AI classes are not covered: they are replayed from saved
 * events and have no video file.
 */
@Slf4j
@RestController
@RequestMapping("/admin-core-service/open/live-classes/v1")
@RequiredArgsConstructor
public class PublicLiveClassApiController {

    static final int MAX_PAGE_SIZE = 200;
    private static final int MAX_PAGE = 100_000;

    private final LiveClassApiAuth auth;
    private final ClassRecordingService service;

    @GetMapping("/recordings")
    public ResponseEntity<Map<String, Object>> list(
            HttpServletRequest request,
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to,
            @RequestParam(value = "session_id", required = false) String sessionId,
            @RequestParam(value = "batch_id", required = false) String batchId,
            @RequestParam(value = "provider", required = false) String provider,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "page_size", defaultValue = "50") int pageSize) {
        LiveClassApiAuth.Principal p = authenticate(request);
        if (page < 0 || page > MAX_PAGE) {
            throw LiveClassApiException.invalid("page", "page must be between 0 and " + MAX_PAGE + ".");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw LiveClassApiException.invalid("page_size", "page_size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        LocalDate fromDate = date("from", from);
        LocalDate toDate = date("to", to);
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw LiveClassApiException.invalid("from", "from must not be after to.");
        }
        return noStore(service.list(p.instituteId(), new ClassRecordingRepository.Filter(fromDate, toDate,
                blankToNull(sessionId), blankToNull(batchId),
                blankToNull(provider) == null ? null : ClassProvider.ofFilter(provider)), page, pageSize));
    }

    @GetMapping("/recordings/{recordingId}")
    public ResponseEntity<Map<String, Object>> one(HttpServletRequest request,
                                                   @PathVariable("recordingId") String recordingId) {
        LiveClassApiAuth.Principal p = authenticate(request);
        Map<String, Object> out = service.one(p.instituteId(), recordingId.trim());
        log.info("live-class-api: link institute={} key={} recording={}", p.instituteId(), p.keyId(),
                out.get("recording_id"));
        return noStore(out);
    }

    @GetMapping("/classes/{classId}/recordings")
    public ResponseEntity<Map<String, Object>> forClass(HttpServletRequest request,
                                                        @PathVariable("classId") String classId) {
        LiveClassApiAuth.Principal p = authenticate(request);
        Map<String, Object> out = service.forClass(p.instituteId(), classId.trim());
        log.info("live-class-api: links institute={} key={} class={}", p.instituteId(), p.keyId(),
                out.get("class_id"));
        return noStore(out);
    }

    private LiveClassApiAuth.Principal authenticate(HttpServletRequest request) {
        return auth.authenticate(request, InstituteApiKeyService.SCOPE_RECORDINGS_READ);
    }

    private static LocalDate date(String param, String value) {
        if (blankToNull(value) == null) return null;
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw LiveClassApiException.invalid(param, param + " must be a date like 2026-12-31.");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Links are personal to the institute and expire: never cached on the way. */
    private static ResponseEntity<Map<String, Object>> noStore(Map<String, Object> body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
