package vacademy.io.admin_core_service.core.security;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AuthoringAnswerAccess;
import vacademy.io.admin_core_service.features.learner_quiz.service.LearnerQuizAccessService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Set;

/**
 * Who a read of course content by id answers: the tests that the slide, chapter and module routes
 * hand to {@link ReadRule}. Each one only answers; nothing is refused and no line is written here.
 *
 * <p>An author of a record is staff of the institute in use (the {@code clientId} header) when a
 * course of that institute holds the record, or the creator of such a course: the people
 * {@link AuthoringAnswerAccess} keeps answers for. A course linked to several institutes has
 * authors in each of them. A request that selects no institute carries no roles; there the caller's
 * token says where they work. A platform super admin passes every test.
 */
@Component
@RequiredArgsConstructor
public class ReadTestsCourseContent {

    private final InstituteAccessValidator instituteAccessValidator;
    private final AuthoringAnswerAccess authoringAnswerAccess;
    private final RecordInstituteResolver recordInstituteResolver;
    private final LearnerQuizAccessService learnerQuizAccessService;
    private final InstituteStaffCheck staffCheck;

    /** An author of the chapter. A request that names no chapter reads none. */
    public boolean authorsChapter(CustomUserDetails user, String chapterId) {
        return !StringUtils.hasText(chapterId) || instituteAccessValidator.isPlatformSuperAdmin(user)
                || worksWhereItIs(user, InstituteRecord.CHAPTER, chapterId)
                || authoringAnswerAccess.keepsAnswersOnChapter(user, chapterId)
                || worksWhereItIsByToken(user, InstituteRecord.CHAPTER, chapterId);
    }

    /** An author of the batch's course. A request that names no batch reads none. */
    public boolean authorsBatch(CustomUserDetails user, String packageSessionId) {
        return !StringUtils.hasText(packageSessionId) || instituteAccessValidator.isPlatformSuperAdmin(user)
                || authoringAnswerAccess.keepsAnswersOnBatch(user, packageSessionId)
                || worksWhereItIsByToken(user, InstituteRecord.BATCH, packageSessionId);
    }

    /** An author of the slide. */
    public boolean authorsSlide(CustomUserDetails user, String slideId) {
        return instituteAccessValidator.isPlatformSuperAdmin(user)
                || worksWhereItIs(user, InstituteRecord.SLIDE, slideId)
                || authoringAnswerAccess.keepsAnswersOnSlide(user, slideId)
                || worksWhereItIsByToken(user, InstituteRecord.SLIDE, slideId);
    }

    /**
     * A learner with a live membership in a batch that has the slide, or an author of the slide.
     * These are the people {@link LearnerQuizAccessService#requireAccess} lets in on the slide, and
     * the creator of its course: the staff that method lets in are authors.
     */
    public boolean readsSlide(CustomUserDetails user, String slideId) {
        return instituteAccessValidator.isPlatformSuperAdmin(user)
                || learnerQuizAccessService.hasLiveMembership(user, slideId)
                || authorsSlide(user, slideId);
    }

    /**
     * Staff of the institute in use, where a batch of that institute has a slide that shows the
     * assessment. The slides of one assessment can be in the courses of several institutes; staff
     * of each of them pass.
     */
    public boolean worksWhereAssessmentIsShown(CustomUserDetails user, String assessmentId) {
        return instituteAccessValidator.isPlatformSuperAdmin(user)
                || worksWhereItIs(user, InstituteRecord.ASSESSMENT_IN_SLIDES, assessmentId);
    }

    /**
     * Staff of the institute in use, where a batch of that institute has the record: one lookup that
     * an index answers. For a chapter or a slide everyone this is true for is an author by
     * {@link AuthoringAnswerAccess} too, which is asked when this is false and also counts the
     * creator of a course and links marked as deleted.
     */
    private boolean worksWhereItIs(CustomUserDetails user, InstituteRecord kind, String id) {
        String institute = instituteAccessValidator.clientInstituteId();
        return StringUtils.hasText(id) && user != null && StringUtils.hasText(user.getUserId())
                && StringUtils.hasText(institute) && instituteAccessValidator.isStaffOfInstitute(user, institute)
                && recordInstituteResolver.institutesOf(kind, List.of(id)).getOrDefault(id, Set.of())
                        .contains(institute);
    }

    /** For a request without the header: staff, by the caller's token, of an institute that has the record. */
    private boolean worksWhereItIsByToken(CustomUserDetails user, InstituteRecord kind, String id) {
        return !StringUtils.hasText(instituteAccessValidator.clientInstituteId()) && user != null && StringUtils.hasText(id)
                && recordInstituteResolver.institutesOf(kind, List.of(id)).getOrDefault(id, Set.of()).stream()
                        .anyMatch(institute -> staffCheck.worksIn(user, institute));
    }
}
