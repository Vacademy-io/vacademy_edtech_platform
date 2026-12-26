package vacademy.io.admin_core_service.features.slide.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A save of a quiz, question or assignment slide names questions, options and texts by id. Such an
 * id is one of three things:
 * <ul>
 *   <li>a row of the slide that is saved: that row is changed;</li>
 *   <li>the id of no row: it is kept for the row the save adds (the editor makes the ids of new
 *       questions and options);</li>
 *   <li>a row of another slide: what this rule is about.</li>
 * </ul>
 * A text is the slide's when the slide, one of its questions or one of its options points to it.
 *
 * <p>{@code security.slide-part-ids.mode} (env SECURITY_SLIDE_PART_IDS_MODE), read at startup:
 * {@code log} (default) saves as with {@code off} and writes, once per save and kind,
 * {@code SLIDE_PART_OTHER_SLIDE kind=quiz_question|quiz_option|option|text|assignment_question|assignment_option
 * slide=... user=... institute=... count=... mode=...}; {@code enforce} writes
 * {@code SLIDE_PART_OTHER_SLIDE_REFUSED} with the same fields and answers 403 before anything is
 * stored; {@code off} looks at nothing. Any other value means log. {@code institute} is the one the
 * caller has selected, {@code count} the number of ids of that kind that are rows of another slide.
 *
 * <p>A service hands over the ids that are not among the rows it has read for the slide, so a save
 * that names only the slide's own rows asks nothing. For the others one statement per kind says
 * which of them are rows of another slide (one statement for each {@value #STATEMENT_IDS} ids).
 *
 * <p>When that statement fails, or anything else the rule looks at, nobody is refused for it:
 * {@code SLIDE_PART_LOOKUP_FAILED kind=... slide=... mode=... error=...} is written with the class
 * of the error and the save goes on. A quiz slide is saved in one transaction and the rule asks
 * inside it: there a statement that fails ends the save, as a failed statement of the save itself
 * does.
 */
@Slf4j
@Component
public class SlidePartIdsGuard implements InitializingBean {

    public static final String PROPERTY = "security.slide-part-ids.mode";

    /** Ids asked about in one statement. */
    static final int STATEMENT_IDS = 10_000;

    /** The rows a slide save names by id. */
    public enum Kind {
        QUIZ_QUESTION, QUIZ_OPTION, OPTION, TEXT, ASSIGNMENT_QUESTION, ASSIGNMENT_OPTION;

        /** The word the log line uses. */
        @Override
        public String toString() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final InstituteAccessValidator validator;
    private final RuleMode mode;

    public SlidePartIdsGuard(InstituteAccessValidator validator, @Value("${" + PROPERTY + ":log}") String mode) {
        this.validator = validator;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("Questions, options and texts named in a slide save are looked up among the slide's own rows: {}={}.",
                PROPERTY, mode);
    }

    /** True when nothing is looked at: a service then reads nothing for this rule either. */
    public boolean isOff() {
        return mode == RuleMode.OFF;
    }

    /**
     * Call before a save stores anything. {@code rule} tells {@link Named} what the save names; the
     * lines are written when it has ended.
     *
     * @param slideId the slide that is saved, for the log line
     * @throws ForbiddenException (403) in enforce mode, when the save names a row of another slide
     */
    public void beforeStoring(String slideId, CustomUserDetails user, Consumer<Named> rule) {
        if (mode == RuleMode.OFF) {
            return;
        }
        Named named = new Named(slideId);
        try {
            rule.accept(named);
        } catch (RuntimeException e) {
            named.failed(null, e);
        }
        if (named.ofOtherSlides.isEmpty()) {
            return;
        }
        boolean enforce = mode == RuleMode.ENFORCE;
        named.ofOtherSlides.forEach((kind, count) -> log.warn("{} kind={} slide={} user={} institute={} count={} mode={}",
                enforce ? "SLIDE_PART_OTHER_SLIDE_REFUSED" : "SLIDE_PART_OTHER_SLIDE", kind,
                InstituteStaffCheck.logId(slideId), InstituteStaffCheck.logId(user == null ? null : user.getUserId()),
                InstituteStaffCheck.logId(validator.clientInstituteId()), count, mode));
        if (enforce) {
            throw new ForbiddenException("Access denied: this record belongs to another slide");
        }
    }

    /** What one save names. */
    public final class Named {

        private final String slideId;
        private final Map<Kind, Integer> ofOtherSlides = new EnumMap<>(Kind.class);

        private Named(String slideId) {
            this.slideId = slideId;
        }

        /**
         * Ids of one kind that are not among the rows the service has read for the slide.
         *
         * @param ofOtherSlides of the ids it is given, those of stored rows that are not this slide's:
         *                      one statement
         */
        public void ids(Kind kind, Collection<String> ids,
                        Function<List<String>, ? extends Collection<String>> ofOtherSlides) {
            List<String> asked = new ArrayList<>(new HashSet<>(ids));
            Set<String> found = new HashSet<>();
            try {
                for (int from = 0; from < asked.size(); from += STATEMENT_IDS) {
                    found.addAll(ofOtherSlides.apply(asked.subList(from, Math.min(asked.size(), from + STATEMENT_IDS))));
                }
            } catch (RuntimeException e) {
                failed(kind, e);
            }
            rowsOfOtherSlides(kind, found.size());
        }

        /** Rows of one kind that the service has read by the ids sent and that are another slide's. */
        public void rowsOfOtherSlides(Kind kind, int count) {
            if (count > 0) {
                ofOtherSlides.merge(kind, count, Integer::sum);
            }
        }

        private void failed(Kind kind, RuntimeException e) {
            log.warn("SLIDE_PART_LOOKUP_FAILED kind={} slide={} mode={} error={}", kind == null ? "-" : kind,
                    InstituteStaffCheck.logId(slideId), mode, e.getClass().getSimpleName());
        }
    }
}
