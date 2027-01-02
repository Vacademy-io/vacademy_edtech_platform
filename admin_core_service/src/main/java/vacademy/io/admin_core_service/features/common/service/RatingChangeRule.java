package vacademy.io.admin_core_service.features.common.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteRecord;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.admin_core_service.features.common.dto.RatingDTO;
import vacademy.io.admin_core_service.features.common.entity.Rating;
import vacademy.io.admin_core_service.features.common.enums.StatusEnum;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * What a signed-in person may store in a rating ({@code POST} and {@code PUT /rating}).
 *
 * <p>Staff of an institute the rated course belongs to store what they ask for: they approve, decline and
 * remove. For everybody else:
 * <ul>
 *   <li>a new rating is the caller's own, has no likes and waits for approval;</li>
 *   <li>the caller may take the own rating back, and may change its text and points: it then waits for
 *       approval again;</li>
 *   <li>any other rating keeps its text, points and status. Asking for another status is refused;</li>
 *   <li>a like or a dislike adds one to the stored number, whatever number the request carries;</li>
 *   <li>a rating that has been removed cannot be changed.</li>
 * </ul>
 *
 * <p>{@code security.rating-changes.mode} (env SECURITY_RATING_CHANGES_MODE), read at startup: {@code log}
 * (default) stores what was asked for and writes {@code RATING_CHANGE_WOULD_DIFFER action=... user=... fields=...}
 * where the rule would store something else ({@code fields=refused} where it would refuse); {@code enforce} writes
 * {@code RATING_CHANGE_KEPT}, or {@code RATING_CHANGE_REFUSED} and answers 403; {@code off} does neither. A lookup
 * that fails changes nothing: {@code RATING_CHANGE_NOT_CHECKED} is written and the request goes on as asked.
 */
@Slf4j
@Component
public class RatingChangeRule implements InitializingBean {

    public static final String PROPERTY = "security.rating-changes.mode";

    static final double MOST_POINTS = 5;

    private final InstituteStaffCheck staff;
    private final RecordInstituteResolver records;
    private final RuleMode mode;

    public RatingChangeRule(InstituteStaffCheck staff, RecordInstituteResolver records,
                            @Value("${" + PROPERTY + ":log}") String mode) {
        this.staff = staff;
        this.records = records;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("Ratings are changed by staff of the course's institute, or in the caller's own name: {}={}.",
                PROPERTY, mode);
    }

    /** What to store for a new rating. */
    public RatingDTO forNew(RatingDTO asked, CustomUserDetails user) {
        return settle("add", asked, user, asked.getSourceType(), asked.getSourceId(), () -> {
            RatingDTO kept = copyOf(asked);
            kept.setUserId(idOf(user));
            kept.setPoints(withinRange(asked.getPoints()));
            kept.setStatus(StatusEnum.PENDING.name());
            kept.setLikes(0);
            kept.setDislikes(0);
            return kept;
        });
    }

    /** What to store for a change of {@code stored}. Call before any field of it is set. */
    public RatingDTO forChange(Rating stored, RatingDTO asked, CustomUserDetails user) {
        return settle("change", asked, user, stored.getSourceType(), stored.getSourceId(), () -> {
            String status = stored.getStatus();
            if (StatusEnum.DELETED.name().equals(status)) {
                throw new ForbiddenException("This rating has been removed");
            }
            boolean own = StringUtils.hasText(stored.getUserId()) && stored.getUserId().equals(idOf(user));
            boolean otherStatus = asked.getStatus() != null && !asked.getStatus().equals(status);
            RatingDTO kept = copyOf(asked);
            kept.setPoints(stored.getPoints());
            kept.setText(stored.getText());
            kept.setStatus(status);
            kept.setLikes(oneMoreAtMost(stored.getLikes(), asked.getLikes()));
            kept.setDislikes(oneMoreAtMost(stored.getDislikes(), asked.getDislikes()));
            if (own && StatusEnum.DELETED.name().equals(asked.getStatus())) {
                kept.setStatus(asked.getStatus());
            } else if (own && saysSomethingElse(stored, asked)) {
                kept.setPoints(withinRange(asked.getPoints()));
                kept.setText(asked.getText());
                kept.setStatus(StatusEnum.PENDING.name());
            } else if (otherStatus) {
                throw new ForbiddenException("Only staff of this institute can do this");
            }
            return kept;
        });
    }

    /** Whether the caller works in an institute the rated course belongs to; a platform super admin always does. */
    public boolean worksWhereItIs(CustomUserDetails user, String sourceType, String sourceId) {
        if (user == null) {
            return false;
        }
        return staff.isPlatformSuperAdmin(user)
                || institutesOf(sourceType, sourceId).stream().anyMatch(institute -> staff.worksIn(user, institute));
    }

    private RatingDTO settle(String action, RatingDTO asked, CustomUserDetails user, String sourceType,
                             String sourceId, Supplier<RatingDTO> forOthers) {
        if (mode == RuleMode.OFF || user == null) {
            return asked;
        }
        boolean works;
        try {
            works = worksWhereItIs(user, sourceType, sourceId);
        } catch (RuntimeException e) {
            log.warn("RATING_CHANGE_NOT_CHECKED action={} user={} error={} mode={}", action,
                    InstituteStaffCheck.logId(user.getUserId()), e.getClass().getSimpleName(), mode);
            return asked;
        }
        if (works) {
            return asked;
        }
        boolean enforce = mode == RuleMode.ENFORCE;
        RatingDTO kept;
        try {
            kept = forOthers.get();
        } catch (ForbiddenException e) {
            log.warn("{} action={} user={} fields=refused mode={}",
                    enforce ? "RATING_CHANGE_REFUSED" : "RATING_CHANGE_WOULD_DIFFER", action,
                    InstituteStaffCheck.logId(user.getUserId()), mode);
            if (enforce) {
                throw e;
            }
            return asked;
        }
        List<String> fields = differences(asked, kept);
        if (!fields.isEmpty()) {
            log.warn("{} action={} user={} fields={} mode={}",
                    enforce ? "RATING_CHANGE_KEPT" : "RATING_CHANGE_WOULD_DIFFER", action,
                    InstituteStaffCheck.logId(user.getUserId()), String.join(",", fields), mode);
        }
        return enforce ? kept : asked;
    }

    /** The institutes of the batch the rating is for, or of the course: some ratings name the course itself. */
    private Set<String> institutesOf(String sourceType, String sourceId) {
        Set<String> institutes = new LinkedHashSet<>();
        if (!StringUtils.hasText(sourceId)) {
            return institutes;
        }
        boolean courseFirst = "PACKAGE".equals(sourceType);
        for (InstituteRecord kind : courseFirst ? List.of(InstituteRecord.COURSE, InstituteRecord.BATCH)
                : List.of(InstituteRecord.BATCH, InstituteRecord.COURSE)) {
            records.institutesOf(kind, List.of(sourceId)).values().forEach(institutes::addAll);
            if (!institutes.isEmpty()) {
                break;
            }
        }
        return institutes;
    }

    private static String idOf(CustomUserDetails user) {
        return StringUtils.hasText(user.getUserId()) ? user.getUserId() : user.getId();
    }

    private static boolean saysSomethingElse(Rating stored, RatingDTO asked) {
        return Double.compare(stored.getPoints(), asked.getPoints()) != 0
                || !Objects.requireNonNullElse(stored.getText(), "").equals(Objects.requireNonNullElse(asked.getText(), ""));
    }

    private static long oneMoreAtMost(long stored, long asked) {
        return asked > stored ? stored + 1 : stored;
    }

    private static double withinRange(double points) {
        return Double.isNaN(points) ? 0 : Math.max(0, Math.min(MOST_POINTS, points));
    }

    private static RatingDTO copyOf(RatingDTO rating) {
        RatingDTO copy = new RatingDTO();
        copy.setId(rating.getId());
        copy.setPoints(rating.getPoints());
        copy.setUserId(rating.getUserId());
        copy.setLikes(rating.getLikes());
        copy.setDislikes(rating.getDislikes());
        copy.setSourceId(rating.getSourceId());
        copy.setSourceType(rating.getSourceType());
        copy.setText(rating.getText());
        copy.setStatus(rating.getStatus());
        return copy;
    }

    /** The names of the fields that would be stored otherwise, never their values. */
    private static List<String> differences(RatingDTO asked, RatingDTO kept) {
        List<String> fields = new ArrayList<>();
        if (!Objects.equals(asked.getUserId(), kept.getUserId())) {
            fields.add("user_id");
        }
        if (Double.compare(asked.getPoints(), kept.getPoints()) != 0) {
            fields.add("points");
        }
        if (!Objects.requireNonNullElse(asked.getText(), "").equals(Objects.requireNonNullElse(kept.getText(), ""))) {
            fields.add("text");
        }
        if (!Objects.equals(asked.getStatus(), kept.getStatus())) {
            fields.add("status");
        }
        if (asked.getLikes() != kept.getLikes()) {
            fields.add("likes");
        }
        if (asked.getDislikes() != kept.getDislikes()) {
            fields.add("dislikes");
        }
        return fields;
    }
}
