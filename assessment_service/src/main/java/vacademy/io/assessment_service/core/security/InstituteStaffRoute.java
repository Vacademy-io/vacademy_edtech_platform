package vacademy.io.assessment_service.core.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A controller method for institute staff. {@link InstituteStaffRouteAspect} evaluates the
 * expressions below against the method's arguments and asks {@link AssessmentInstituteGuard}
 * whether the caller may go on.
 *
 * <p>Every attribute takes SpEL expressions over the parameter names ({@code "#assessmentId"},
 * {@code "#request?.attemptIds"}). A value may be an id, a comma separated list of ids, or a
 * (nested) collection of ids; blanks are ignored. The institute is the caller's own (the
 * {@code clientId} header); each id in {@link #institutes()} must be that one, and each record
 * must belong to it. An id that matches no record is left to the method, which answers as before.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface InstituteStaffRoute {

    String[] institutes() default {};

    String[] assessments() default {};

    String[] sections() default {};

    String[] attempts() default {};

    String[] registrations() default {};

    String[] reattemptRequests() default {};

    String[] exportJobs() default {};

    /** Papers read or copied from: the institute's own, a public one, or one of the Question Library. */
    String[] papersRead() default {};

    /** Papers changed: the institute's own, or one the caller created. */
    String[] papersChanged() default {};

    /** Questions put into an assessment: the institute's own, public, of the Question Library, or of no one. */
    String[] questionsUsed() default {};

    /** Questions whose content is changed: the institute's own, or of no one. */
    String[] questionsChanged() default {};

    /**
     * True for a route the learner app calls too: no staff role is needed. The assessment must
     * belong to the institute the caller holds a role in, be public, or have the caller registered.
     */
    boolean openToParticipants() default false;
}
