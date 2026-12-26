package vacademy.io.admin_core_service.features.learner.service;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;

import java.util.ArrayList;

/**
 * What the enrol routes that need no login ({@code /v1/learner/enroll} and
 * {@code /v2/learner/enroll}) answer about the user they enrolled. Used by those two controllers
 * only: every other caller of the enrol services gets the services' own answer.
 */
@Slf4j
@Component
public class PublicEnrollAnswer {

    /**
     * {@code enrol.answer.existing-account} (env ENROL_ANSWER_EXISTING_ACCOUNT). {@code full}
     * (default) answers with the account as it is stored. {@code minimal} answers, for an account
     * that existed before the call, with its id and nothing else of the stored account; the
     * e-mail address is added only when the request carried the same address (trimmed, letter
     * case ignored), and then as the request wrote it. An account that the call created is
     * answered in full with either value: the page signs the new learner in with the username
     * and the first password it reads there. Any other value is read as {@code full}.
     */
    @Value("${enrol.answer.existing-account:full}")
    String enrolAnswerExistingAccount = "full";

    @PostConstruct
    void logSetting() {
        log.info("Enrol answer about an account that already existed: enrol.answer.existing-account={}.",
                minimal() ? "minimal" : "full");
    }

    public boolean minimal() {
        return "minimal".equalsIgnoreCase(
                enrolAnswerExistingAccount == null ? "" : enrolAnswerExistingAccount.trim());
    }

    /**
     * The answer of an enrol call for the value {@code minimal}. The user of an account that
     * {@code accountOrigin} does not know as created by this call is replaced by
     * {@link #idAndTypedEmail}; a call that cannot tell (no note, an account named by its id, a
     * payment confirmation) counts as an account that existed. Everything outside {@code user}
     * stays as the service returned it, and so does an answer without a user.
     *
     * @param requestUser the user object of the request, as it was before the enrol service ran
     *                    (the service replaces the request's user with the account). An answer
     *                    that carries this same object carries no stored address to compare
     *                    with, so its e-mail address is left out.
     * @param typedEmail  the e-mail address of {@code requestUser}, also read before the enrol
     *                    service ran
     */
    public LearnerEnrollResponseDTO withExistingAccountReduced(LearnerEnrollResponseDTO answer,
            EnrollAccountOrigin accountOrigin, UserDTO requestUser, String typedEmail) {
        if (answer == null || answer.getUser() == null) {
            return answer;
        }
        UserDTO user = answer.getUser();
        if (accountOrigin != null && accountOrigin.createdInThisCall(user.getId())) {
            return answer;
        }
        answer.setUser(idAndTypedEmail(user, user == requestUser ? null : typedEmail));
        return answer;
    }

    /**
     * A new user that carries the account's id; the typed e-mail address when it is the
     * account's; and a role list that is empty where the account's is a list. Every other field
     * reads as it does for an account in which it was never filled. The account's own object is
     * not changed: other code of the same request may still hold it.
     */
    static UserDTO idAndTypedEmail(UserDTO account, String typedEmail) {
        UserDTO reduced = new UserDTO();
        reduced.setId(account.getId());
        if (StringUtils.hasText(typedEmail) && account.getEmail() != null
                && typedEmail.trim().equalsIgnoreCase(account.getEmail().trim())) {
            reduced.setEmail(typedEmail);
        }
        if (account.getRoles() != null) {
            reduced.setRoles(new ArrayList<>());
        }
        return reduced;
    }
}
