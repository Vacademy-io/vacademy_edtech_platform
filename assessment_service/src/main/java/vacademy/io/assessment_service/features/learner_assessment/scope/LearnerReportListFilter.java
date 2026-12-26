package vacademy.io.assessment_service.features.learner_assessment.scope;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.core.security.AssessmentInstituteGuard;
import vacademy.io.assessment_service.features.assessment.dto.admin_get_dto.StudentReportFilter;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The filter of the learner report list is the one the learner app sends: attempts that are
 * {@code ENDED}, with a release status of {@code RELEASED}, or of {@code RELEASED} and
 * {@code PENDING}. With that filter the list holds only tests the caller has an ended attempt of,
 * and the marks of a row are shown or withheld as the report detail route decides for the same
 * attempt: shown for a released result, withheld for one that is pending.
 *
 * <p>In enforce mode the status filter becomes {@code ENDED}, whatever was sent. The release
 * filter keeps the values of the request that the app sends; a request that names none (no list,
 * an empty list, or a list of blanks) gets both values, and a list that holds none of them matches
 * no row. A list is never passed on empty: the query reads an empty list as no condition. The
 * institute named is used as sent. A platform super admin is answered as asked, without a line.
 *
 * <p>{@code assessment.report-list-filter.mode} (env ASSESSMENT_REPORT_LIST_FILTER_MODE):
 * {@code off} = the filter as sent, no line; {@code log} (default, and any unknown value) = the
 * filter as sent, and a {@code REPORT_LIST_FILTER_OUTSIDE_APP} line when the status or release
 * filter is not one the app sends or the institute named is not the one in the {@code clientId}
 * header; {@code enforce} = the same line and the rule above. One line per caller and kind of
 * filter in ten minutes. The line carries ids and fixed words only: a value that is not a known
 * status is written as {@code other}. No error of the check reaches the caller.
 */
@Slf4j
@Component
public class LearnerReportListFilter {

    public static final String PROPERTY = "assessment.report-list-filter.mode";
    static final String MARKER = "REPORT_LIST_FILTER_OUTSIDE_APP";

    static final String ENDED = "ENDED";
    static final String RELEASED = "RELEASED";
    static final String PENDING = "PENDING";
    /** Stands in a list for "no row": no attempt carries this as its release status. */
    static final String NO_MATCH = "__none__";

    /** The release statuses the app asks for, in the order it sends them. */
    private static final List<String> APP_RELEASE = List.of(RELEASED, PENDING);
    private static final Set<String> STATUS_WORDS = Set.of(ENDED, "LIVE", "PREVIEW", PENDING);
    private static final Set<String> RELEASE_WORDS = Set.of(RELEASED, PENDING);

    private final ScopeMode mode;
    private final ScopeLines lines;

    public LearnerReportListFilter(@Value("${assessment.report-list-filter.mode:log}") String mode, ScopeLines lines) {
        this.mode = ScopeMode.read(PROPERTY, mode, log);
        this.lines = lines;
    }

    /** In enforce mode the filter then asks what the app asks; in the other modes it is left as sent. */
    public void apply(CustomUserDetails user, String clientId, String instituteId, StudentReportFilter filter) {
        if (mode.off() || filter == null) {
            return;
        }
        try {
            String caller = user == null ? null : user.getUserId();
            if (caller != null && AssessmentInstituteGuard.isSuperAdmin(user)) {
                return;
            }
            Set<String> status = values(filter.getStatus());
            Set<String> release = values(filter.getReleaseResultStatus());
            boolean appStatus = status.equals(Set.of(ENDED));
            boolean appRelease = release.equals(Set.of(RELEASED)) || release.equals(Set.of(RELEASED, PENDING));
            boolean appInstitute = StringUtils.hasText(clientId) && clientId.equals(instituteId);
            if (!appStatus || !appRelease || !appInstitute) {
                outsideAppLine(caller, clientId, instituteId, appInstitute,
                        words(filter.getStatus(), status, STATUS_WORDS),
                        words(filter.getReleaseResultStatus(), release, RELEASE_WORDS));
            }
            if (mode.enforces()) {
                filter.setStatus(List.of(ENDED));
                filter.setReleaseResultStatus(appRelease(release));
            }
        } catch (RuntimeException e) {
            log.warn("Report list filter check could not be made: {}", e.getClass().getSimpleName());
        }
    }

    /** A line that cannot be written decides nothing. */
    private void outsideAppLine(String caller, String clientId, String instituteId, boolean appInstitute,
                                String statusWords, String releaseWords) {
        try {
            if (lines.first(MARKER, ScopeLines.safe(caller), statusWords, releaseWords, String.valueOf(appInstitute))) {
                log.warn("REPORT_LIST_FILTER_OUTSIDE_APP user={} institute_named={} header_institute={} status={} release_status={} mode={} app={}",
                        ScopeLines.safe(caller), ScopeLines.safe(instituteId), ScopeLines.safe(clientId),
                        statusWords, releaseWords, mode, ScopeLines.app());
            }
        } catch (RuntimeException e) {
            log.warn("Report list line could not be written: {}", e.getClass().getSimpleName());
        }
    }

    /** The release statuses of the request that the app sends; both when it names none; no row when it names only others. */
    private static List<String> appRelease(Set<String> sent) {
        if (sent.isEmpty()) {
            return APP_RELEASE;
        }
        List<String> kept = APP_RELEASE.stream().filter(sent::contains).toList();
        return kept.isEmpty() ? List.of(NO_MATCH) : kept;
    }

    /** The values a list names: a request without one sends no list, an empty list or a list holding null. */
    private static Set<String> values(List<String> sent) {
        Set<String> named = new LinkedHashSet<>();
        if (sent != null) {
            sent.stream().filter(StringUtils::hasText).forEach(named::add);
        }
        return named;
    }

    /** The list as the line carries it: known words in a fixed order, {@code other} for anything else. */
    private static String words(List<String> sent, Set<String> named, Set<String> known) {
        if (sent == null) {
            return "missing";
        }
        if (named.isEmpty()) {
            return "empty";
        }
        Set<String> out = new TreeSet<>();
        named.forEach(value -> out.add(known.contains(value) ? value : "other"));
        return String.join(",", out);
    }
}
