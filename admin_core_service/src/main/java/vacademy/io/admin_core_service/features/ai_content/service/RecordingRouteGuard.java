package vacademy.io.admin_core_service.features.ai_content.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.CallerRouteRules;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.ai_content.entity.AiContentSource;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.meeting.dto.MeetingRecordingDTO;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Who may use what is made from a class recording (its transcript, its study notes, the tests
 * generated from it): someone who works in the institute the recording is of.
 * <ul>
 *   <li>{@link #requireStaff}: for a recording the service has found on the class date the
 *       request names. The institute is the one stored with the recording; before the first
 *       transcript nothing is stored, and it is the institute of that class date.</li>
 *   <li>{@link #requireStaffAndDate}: for the routes that find the recording by its id alone. The
 *       class date the request names must also be one of the recording's: the date stored with
 *       it, or a date whose own list of recordings holds it (one meeting can serve several
 *       dates).</li>
 *   <li>{@link #requireStaffAndArtifact}: for a generated test the request names by its id. It
 *       must be made from the recording the request names; the institute is the one stored with
 *       that recording.</li>
 * </ul>
 * Who works in an institute is decided as in {@link CallerRouteRules}, for the recording's
 * institute: a staff role there in the signed token, which holds for every institute, or
 * {@link InstituteAccessValidator#isStaffOfInstitute}. So a teacher of two institutes passes
 * whichever of them the {@code clientId} header names. A platform super admin passes all of it.
 *
 * <p>{@code security.recording-routes.mode} (env SECURITY_RECORDING_ROUTES_MODE):
 * <ul>
 *   <li>{@code off}: nothing is checked.</li>
 *   <li>{@code log} (default, and any other value): every request is answered as with
 *       {@code off}. One outside a rule is written as
 *       {@code RECORDING_ROUTE_WOULD_REFUSE route=... reason=not_staff|other_institute|other_date|other_artifact user=... institute=... recording=... mode=log}.</li>
 *   <li>{@code enforce}: such a request is answered 403, before anything is started, stored,
 *       charged or published, and the same line is written with {@code mode=enforce}.</li>
 * </ul>
 * In the line {@code institute} is the recording's; with {@code other_artifact} it is the one of the
 * recording the test was made from. {@code not_staff} is a caller with another role there (a
 * learner), {@code other_institute} one without any. The first rule a request is outside of is
 * written, so one line per request. When a question cannot be answered, {@code log} and
 * {@code enforce} both write {@code RECORDING_ROUTE_LOOKUP_FAILED} with {@code reason=unknown} and
 * the request goes on. Only ids are logged.
 *
 * <p>The services pass on the rows they have read, and go on with the one read here. At most one
 * statement is added to a request: the institute of the class date while nothing is stored (kept
 * for five minutes), the recordings of the class date when it is not the stored one, or the
 * recording of a test that is published already or is not ready. For a learner whose staff role is
 * newer than their token the validator reads the institute's settings once more.
 */
@Slf4j
@Component
public class RecordingRouteGuard {

    public static final String TRANSCRIBE = "recording.transcribe";
    public static final String GET_TRANSCRIPT = "recording.getTranscript";
    public static final String SAVE_STUDY_NOTES = "recording.saveStudyNotes";
    public static final String CREATE_ASSESSMENT = "recording.createAssessment";
    public static final String LIST_ASSESSMENTS = "recording.listAssessments";
    public static final String PUBLISH_ASSESSMENT = "recording.publishAssessment";

    static final String NOT_STAFF = "not_staff";
    static final String OTHER_INSTITUTE = "other_institute";
    static final String OTHER_DATE = "other_date";
    static final String OTHER_ARTIFACT = "other_artifact";

    private static final TypeReference<List<MeetingRecordingDTO>> RECORDINGS = new TypeReference<>() {
    };

    private enum Mode {
        OFF("off"), LOG("log"), ENFORCE("enforce");

        private final String word;

        Mode(String word) {
            this.word = word;
        }
    }

    /** What the lines name of a request: the route, the caller and the recording. */
    private record Asked(String route, CustomUserDetails user, String recordingId) {
    }

    private final InstituteAccessValidator instituteAccessValidator;
    private final RecordInstituteResolver recordInstituteResolver;
    private final ObjectMapper objectMapper;
    private final Mode mode;
    /** The institute of a class date; a date without one is asked about each time. */
    private final Cache<String, String> institutesOfDates = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5)).maximumSize(10_000).build();

    public RecordingRouteGuard(InstituteAccessValidator instituteAccessValidator,
                               RecordInstituteResolver recordInstituteResolver,
                               ObjectMapper objectMapper,
                               @Value("${security.recording-routes.mode:log}") String mode) {
        this.instituteAccessValidator = instituteAccessValidator;
        this.recordInstituteResolver = recordInstituteResolver;
        this.objectMapper = objectMapper;
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = "off".equals(value) ? Mode.OFF : "enforce".equals(value) ? Mode.ENFORCE : Mode.LOG;
        log.info("security.recording-routes.mode={}", this.mode.word);
    }

    /**
     * The caller works in the institute of a recording that is on the class date the request names.
     *
     * @param stored          the row stored with the recording, as the service read it; null when there is none
     * @param instituteOfDate the institute of that class date, asked only when nothing is stored
     * @throws ForbiddenException (403) in enforce mode, for any other caller
     */
    public void requireStaff(String route, CustomUserDetails user, String recordingId, AiContentSource stored,
                             Supplier<String> instituteOfDate) {
        if (passesUnchecked(user)) {
            return;
        }
        Asked asked = new Asked(route, user, recordingId);
        String institute;
        try {
            institute = stored != null ? stored.getInstituteId() : instituteOfDate.get();
        } catch (RuntimeException e) {
            couldNotTell(asked, null, nameOf(e));
            return;
        }
        worksIn(asked, institute);
    }

    /** The institute of a class date, for a service that has not read the class; null when none is found. */
    public String instituteOfDate(String scheduleId) {
        return institutesOfDates.get(scheduleId, date -> {
            List<String> institutes = recordInstituteResolver.ofLiveSessionSchedule(date);
            return institutes.isEmpty() || !StringUtils.hasText(institutes.get(0)) ? null : institutes.get(0);
        });
    }

    /**
     * The caller works in the institute of the recording, and the class date the request names is
     * one of the recording's.
     *
     * @param stored the row stored with the recording, as the service read it
     * @throws ForbiddenException (403) in enforce mode, for a request outside these rules
     */
    public void requireStaffAndDate(String route, CustomUserDetails user, String scheduleId, String recordingId,
                                    AiContentSource stored) {
        if (passesUnchecked(user)) {
            return;
        }
        Asked asked = new Asked(route, user, recordingId);
        if (!worksIn(asked, stored.getInstituteId())) {
            return;
        }
        boolean ofThisDate;
        try {
            ofThisDate = scheduleId.equals(dateStoredWith(stored)) || isOnTheListOf(scheduleId, recordingId);
        } catch (RuntimeException e) {
            couldNotTell(asked, stored.getInstituteId(), nameOf(e));
            return;
        }
        if (!ofThisDate) {
            refuse(asked, stored.getInstituteId(), OTHER_DATE, "This recording is not one of this class date");
        }
    }

    /**
     * A generated test was made from the recording the request names, and the caller works in the
     * institute of that recording.
     *
     * @param sourceOfArtifact reads the row the test was made from
     * @return that row when it was read here, for the service to go on with; null when it was not
     * @throws ForbiddenException (403) in enforce mode, for a request outside these rules
     */
    public AiContentSource requireStaffAndArtifact(String route, CustomUserDetails user, String recordingId,
                                                   Supplier<Optional<AiContentSource>> sourceOfArtifact) {
        if (passesUnchecked(user)) {
            return null;
        }
        Asked asked = new Asked(route, user, recordingId);
        AiContentSource source;
        try {
            source = sourceOfArtifact.get().orElse(null);
        } catch (RuntimeException e) {
            couldNotTell(asked, null, nameOf(e));
            return null;
        }
        if (source == null) {
            couldNotTell(asked, null, "no_source");
            return null;
        }
        if (RecordingTranscriptionService.SOURCE_TYPE_BBB_RECORDING.equals(source.getSourceType())
                && recordingId.equals(source.getSourceId())) {
            worksIn(asked, source.getInstituteId());
        } else {
            refuse(asked, source.getInstituteId(), OTHER_ARTIFACT, "This assessment was not made from this recording");
        }
        return source;
    }

    private boolean passesUnchecked(CustomUserDetails user) {
        return mode == Mode.OFF || instituteAccessValidator.isPlatformSuperAdmin(user);
    }

    /** True when the caller works in {@code institute}. False after a line: refused, or not to be told. */
    private boolean worksIn(Asked asked, String institute) {
        if (!StringUtils.hasText(institute)) {
            couldNotTell(asked, null, "no_institute");
            return false;
        }
        // The token is asked first: it is at hand, and it lists every institute of the caller.
        HttpServletRequest request = currentRequest();
        if ((request != null && CallerRouteRules.isStaffInToken(request, asked.user(), institute))
                || instituteAccessValidator.isStaffOfInstitute(asked.user(), institute)) {
            return true;
        }
        if (hasAnotherRoleAt(institute, request, asked.user())) {
            refuse(asked, institute, NOT_STAFF, "Only staff of this institute can do this");
        } else {
            refuse(asked, institute, OTHER_INSTITUTE, "This recording belongs to another institute");
        }
        return false;
    }

    /** For a caller who is not staff of {@code institute}: the token or the loaded authorities place them there. */
    private boolean hasAnotherRoleAt(String institute, HttpServletRequest request, CustomUserDetails user) {
        return (request != null && CallerRouteRules.isListedInToken(request, institute))
                || (institute.equals(instituteAccessValidator.clientInstituteId())
                        && user != null && user.getAuthorities() != null && !user.getAuthorities().isEmpty());
    }

    /** The class date written with the recording when its transcript was last asked for; null when none can be read. */
    private String dateStoredWith(AiContentSource stored) {
        if (!StringUtils.hasText(stored.getMetadataJson())) {
            return null;
        }
        try {
            return objectMapper.readTree(stored.getMetadataJson()).path("session_schedule_id").asText(null);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private boolean isOnTheListOf(String scheduleId, String recordingId) {
        String recordings = recordInstituteResolver.recordingsOfLiveSessionSchedule(scheduleId);
        if (recordings == null) {
            return false;
        }
        try {
            List<MeetingRecordingDTO> listed = objectMapper.readValue(recordings, RECORDINGS);
            return listed != null && listed.stream()
                    .anyMatch(recording -> recording != null && recordingId.equals(recording.getRecordingId()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the recordings of the class date cannot be read", e);
        }
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
    }

    /** Writes the line; in enforce mode answers 403 with {@code message}. */
    private void refuse(Asked asked, String institute, String reason, String message) {
        log.info("RECORDING_ROUTE_WOULD_REFUSE route={} reason={} user={} institute={} recording={} mode={}",
                asked.route(), reason, userOf(asked), logId(institute), logId(asked.recordingId()), mode.word);
        if (mode == Mode.ENFORCE) {
            throw new ForbiddenException(message);
        }
    }

    /** Writes that a question was left open. The request goes on, also in enforce mode. */
    private void couldNotTell(Asked asked, String institute, String error) {
        log.warn("RECORDING_ROUTE_LOOKUP_FAILED route={} reason=unknown user={} institute={} recording={} error={} mode={}",
                asked.route(), userOf(asked), logId(institute), logId(asked.recordingId()), error, mode.word);
    }

    private static String nameOf(RuntimeException e) {
        return NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName();
    }

    private static String userOf(Asked asked) {
        return logId(asked.user() == null ? null : asked.user().getUserId());
    }

    /** An id as the lines above write it: letters, digits, {@code _} and {@code -}; {@code -} when there is none; else {@code invalid}. */
    private static String logId(String id) {
        if (!StringUtils.hasText(id)) {
            return "-";
        }
        return id.matches("[A-Za-z0-9_-]{1,255}") ? id : "invalid";
    }
}
