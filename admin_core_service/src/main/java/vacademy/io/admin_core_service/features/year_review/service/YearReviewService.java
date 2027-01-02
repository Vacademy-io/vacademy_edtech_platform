package vacademy.io.admin_core_service.features.year_review.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.year_review.dto.InstituteYearReviewDTO;
import vacademy.io.admin_core_service.features.year_review.dto.LearnerStorySettingsRequest;
import vacademy.io.admin_core_service.features.year_review.dto.LearnerYearReviewDTO;
import vacademy.io.admin_core_service.features.year_review.repository.YearReviewStore;
import vacademy.io.admin_core_service.features.year_review.repository.YearReviewStore.InstituteRow;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reads the finished year reviews. The numbers are worked out once, outside the app. */
@Slf4j
@Service
@RequiredArgsConstructor
public class YearReviewService {

    public static final int YEAR = 2026;
    private static final long SWITCHED_ON_CACHE_MS = 60_000L;

    private final YearReviewStore store;
    private final FacultySubjectPackageSessionMappingRepository facultyMappings;
    private final InstituteSubOrgRepository branches;
    private final ObjectMapper json;
    private Clock clock = Clock.systemUTC();

    private record SwitchedOn(Set<String> institutes, long rereadAt) {
    }

    private volatile SwitchedOn switchedOn = new SwitchedOn(Set.of(), Long.MIN_VALUE);
    private final AtomicBoolean rereading = new AtomicBoolean();

    void setClock(Clock clock) {
        this.clock = clock;
    }

    /**
     * An admin of one of the institute's branches also holds the ADMIN role of the institute;
     * the review is about the whole institute, so it is not theirs to see. Somebody who runs a
     * branch of another institute is not meant. A failed lookup refuses.
     */
    public void requireWholeInstituteAdmin(String userId, String instituteId) {
        if (!StringUtils.hasText(userId) || worksInABranchOf(instituteId, userId)) {
            throw new ForbiddenException("Access denied: the review is for admins of the whole institute");
        }
    }

    private boolean worksInABranchOf(String instituteId, String userId) {
        List<String> own = facultyMappings.findDistinctSubOrgIdsByUserAndLinkage(userId, List.of("ACTIVE"));
        return !own.isEmpty() && !branches.findByInstituteIdAndSuborgIdIn(instituteId, own).isEmpty();
    }

    public InstituteYearReviewDTO forAdmins(String instituteId) {
        return store.institute(instituteId, YEAR).filter(InstituteRow::adminVisible)
                .map(row -> new InstituteYearReviewDTO(true, YEAR, read(row.payloadJson()),
                        learners(instituteId, row)))
                .orElseGet(InstituteYearReviewDTO::none);
    }

    private InstituteYearReviewDTO.Learners learners(String instituteId, InstituteRow row) {
        return new InstituteYearReviewDTO.Learners(row.learnerOn(), row.learnerFrom(), row.learnerUntil(),
                row.closingMessage(), store.stories(instituteId, YEAR, false),
                store.stories(instituteId, YEAR, true), read(row.sampleJson()), read(row.themeJson()));
    }

    public InstituteYearReviewDTO saveLearnerSettings(String instituteId, LearnerStorySettingsRequest request,
                                                      String userId) {
        String message = request.closingMessage() == null ? null : request.closingMessage().strip();
        if (request.on() == null && message == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Nothing to change");
        }
        if (message != null && message.length() > LearnerStorySettingsRequest.MAX_CLOSING_MESSAGE) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The closing message can have up to "
                    + LearnerStorySettingsRequest.MAX_CLOSING_MESSAGE + " characters");
        }
        store.saveLearnerSettings(instituteId, YEAR, request.on(), message, userId, clock.instant());
        switchedOn = new SwitchedOn(switchedOn.institutes(), Long.MIN_VALUE);
        return forAdmins(instituteId);
    }

    /**
     * Asked on every learner's home page, by institutes that have no review too: those are
     * answered from a list kept for a minute, without a query.
     */
    public LearnerYearReviewDTO forLearner(String instituteId, String userId) {
        if (!institutesSwitchedOn().contains(instituteId)) {
            return LearnerYearReviewDTO.none();
        }
        Instant now = clock.instant();
        return store.institute(instituteId, YEAR).filter(row -> row.openToLearnersAt(now))
                .flatMap(row -> store.story(instituteId, YEAR, userId)
                        .map(story -> new LearnerYearReviewDTO(true, YEAR, read(story), read(row.themeJson()),
                                row.closingMessage())))
                .orElseGet(LearnerYearReviewDTO::none);
    }

    public void opened(String instituteId, String userId) {
        if (institutesSwitchedOn().contains(instituteId)) {
            store.markOpened(instituteId, YEAR, userId, clock.instant());
        }
    }

    /**
     * One request reads the list again while the others go on with the last one. After a failed
     * read everybody goes on with it for another minute: no home page waits for a review.
     */
    private Set<String> institutesSwitchedOn() {
        long now = clock.millis();
        if (now >= switchedOn.rereadAt() && rereading.compareAndSet(false, true)) {
            Set<String> institutes = switchedOn.institutes();
            try {
                institutes = store.institutesSwitchedOnForLearners(YEAR);
            } catch (DataAccessException failed) {
                log.warn("YEAR_REVIEW_LIST_NOT_READ error={}", failed.getClass().getSimpleName());
            } finally {
                switchedOn = new SwitchedOn(institutes, now + SWITCHED_ON_CACHE_MS);
                rereading.set(false);
            }
        }
        return switchedOn.institutes();
    }

    private JsonNode read(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            return json.readTree(text);
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException("A year review record is not valid JSON", broken);
        }
    }
}
