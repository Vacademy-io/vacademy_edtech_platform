package vacademy.io.admin_core_service.features.applications.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.applications.messages.MessageRunner;
import vacademy.io.admin_core_service.features.applications.step.SelectionStepConfig;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.intake.entity.Intake;
import vacademy.io.admin_core_service.features.intake.repository.IntakeRepository;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.entity.Institute;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** What applicants are sent. Runs after the commit and swallows its own failures: the decision stands either way. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApplicationMessages {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final IntakeRepository intakes;
    private final InstituteRepository institutes;
    private final OnboardingStepRepository steps;
    private final AuthService authService;
    private final NotificationService notifications;
    private final NamedParameterJdbcTemplate jdbc;
    private final MessageRunner messages;

    /** A login for somebody who will fill in the steps themselves. Enrolled people have one already. */
    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(ApplicationOpened event) {
        try {
            boolean online = intakes.findById(event.intakeId()).map(Intake::isApplicantsFillOnline).orElse(false);
            if (!online || isStudent(event.instituteId(), event.userId())) return;
            authService.addRolesToUserInternal(event.userId(), List.of("STUDENT"), event.instituteId());
            if (cameByLink(event)) return;
            authService.sendCredToUsers(List.of(event.userId()));
        } catch (Exception e) {
            log.warn("applications.login_not_sent userId={}: {}", event.userId(), e.getMessage());
        }
    }

    /** They are signed in already, and come back through the same link: a password would only confuse. */
    private boolean cameByLink(ApplicationOpened event) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM admission_apply_link l JOIN audience_response r ON r.id = l.response_id
                               WHERE l.intake_id = :intakeId AND r.user_id = :userId AND l.applied_at IS NOT NULL)
                """, new MapSqlParameterSource("intakeId", event.intakeId()).addValue("userId", event.userId()), Boolean.class));
    }

    private boolean isStudent(String instituteId, String userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM student_session_institute_group_mapping
                               WHERE institute_id = :instituteId AND user_id = :userId AND status = 'ACTIVE')
                """, new MapSqlParameterSource("instituteId", instituteId).addValue("userId", userId), Boolean.class));
    }

    record Offer(String choiceId, String runId, String userId, String flowId, String course, String intake, LocalDate until) {
    }

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(OffersMade event) {
        List<Offer> offers = jdbc.query("""
                SELECT c.id AS choice_id, run.id AS run_id, COALESCE(NULLIF(run.resolved_subject_user_id, ''), run.subject_user_id) AS user_id, run.flow_id,
                       p.package_name, l.level_name, i.name AS intake_name, c.offer_expires_on
                FROM admission_application_choice c
                JOIN admission_application a ON a.id = c.application_id
                JOIN intake i ON i.id = a.intake_id
                JOIN onboarding_instance run ON run.id = a.onboarding_instance_id
                JOIN intake_programme ip ON ip.id = c.programme_id
                LEFT JOIN package p ON p.id = ip.package_id
                LEFT JOIN level l ON l.id = ip.level_id
                WHERE c.id IN (:ids) AND c.decision = 'OFFERED'
                """, new MapSqlParameterSource("ids", event.choiceIds()), (rs, n) -> new Offer(rs.getString("choice_id"), rs.getString("run_id"), rs.getString("user_id"),
                rs.getString("flow_id"), course(rs.getString("package_name"), rs.getString("level_name")), rs.getString("intake_name"),
                rs.getObject("offer_expires_on", LocalDate.class)));
        String institute = institutes.findById(event.instituteId()).map(Institute::getInstituteName).orElse("");
        for (Offer offer : offers) {
            try {
                tell(event.instituteId(), institute, offer);
            } catch (Exception e) {
                log.warn("applications.offer_not_told userId={}: {}", offer.userId(), e.getMessage());
            }
        }
    }

    private void tell(String instituteId, String institute, Offer offer) {
        String title = "You have been offered a place: " + offer.course();
        String until = offer.until() == null ? "" : " Please accept by " + DAY.format(offer.until()) + ".";
        notifications.createSystemAlertAnnouncement(instituteId, List.of(offer.userId()), title,
                "Open your admission to accept or decline it." + until, "SYSTEM", institute, "ADMIN", null);
        // The institute's own message for this, where it has one.
        if (messages.offerMade(offer.flowId(), offer.choiceId(), offer.runId(), offer.userId(), offer.until())) return;
        UserDTO user = authService.getUsersFromAuthServiceByUserIds(List.of(offer.userId())).stream().findFirst().orElse(null);
        if (user == null || !StringUtils.hasText(user.getEmail())) return;
        notifications.sendHtmlEmailViaUnified(user.getEmail(), title,
                email(user.getFullName(), institute, offer, message(offer.flowId())), instituteId, null, null, "UTILITY_EMAIL", "admission-offer");
    }

    private String message(String flowId) {
        return steps.findByFlowIdAndStatusOrderByStepOrderAsc(flowId, "ACTIVE").stream()
                .filter(s -> OnboardingStepTypeEnum.SELECTION.name().equalsIgnoreCase(s.getStepType()))
                .findFirst().map((OnboardingStep s) -> SelectionStepConfig.of(s).offerMessage()).orElse(null);
    }

    static String email(String name, String institute, Offer offer, String message) {
        StringBuilder body = new StringBuilder("<p>Dear ").append(text(StringUtils.hasText(name) ? name : "applicant")).append(",</p><p>")
                .append(text(institute)).append(" is pleased to offer you a place in <b>").append(text(offer.course()))
                .append("</b> (").append(text(offer.intake())).append(").</p>");
        if (StringUtils.hasText(message)) body.append("<p>").append(text(message).replace("\n", "<br>")).append("</p>");
        body.append("<p>Sign in to your student account to accept or decline this offer");
        if (offer.until() != null) body.append(" by <b>").append(DAY.format(offer.until())).append("</b>");
        return body.append(", or reply to the institute.</p>").toString();
    }

    private static String text(String raw) {
        return HtmlUtils.htmlEscape(raw == null ? "" : raw, "UTF-8");
    }

    static String course(String packageName, String levelName) {
        return StringUtils.hasText(levelName) && !"DEFAULT".equalsIgnoreCase(levelName) ? packageName + ", " + levelName : packageName;
    }
}
