package vacademy.io.community_service.feature.question_bank.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.community_service.config.RuleMode;
import vacademy.io.community_service.feature.presentation.controller.PresentationAccess;

/**
 * The question bank is for staff: {@code /get-entity}, {@code /add-tags-to-entity} and
 * {@code /get-tags-of-entity}. Staff and platform super admins are told as in
 * {@link PresentationAccess}; the institutes share the bank, so no institute is compared.
 *
 * <p>{@code security.question-bank.mode} (env QUESTION_BANK_ROUTES_MODE), read at startup:
 * {@code off} checks nothing; {@code log} (default) writes
 * {@code QUESTION_BANK_WOULD_REFUSE route= reason= user= mode=} for a caller who is not staff and
 * serves the request; {@code enforce} writes the line and answers 403. Any other value is {@code log}.
 */
@Slf4j
@Component
public class QuestionBankAccess {

    private final RuleMode mode;

    public QuestionBankAccess(@Value("${security.question-bank.mode:log}") String mode) {
        this.mode = RuleMode.of(mode);
        log.info("Question bank routes: security.question-bank.mode={}.", this.mode);
    }

    public void check(String route) {
        if (mode == RuleMode.OFF) {
            return;
        }
        CustomUserDetails user = PresentationAccess.currentUser();
        String reason = PresentationAccess.reason(user, null, null);
        if (reason == null) {
            return;
        }
        log.warn("QUESTION_BANK_WOULD_REFUSE route={} reason={} user={} mode={}", route, reason,
                user == null ? null : user.getUserId(), mode);
        if (mode == RuleMode.ENFORCE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only staff can do this");
        }
    }
}
