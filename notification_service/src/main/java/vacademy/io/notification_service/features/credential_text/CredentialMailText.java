package vacademy.io.notification_service.features.credential_text;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code credential-mails.text} (env CREDENTIAL_MAILS_TEXT): what the message history keeps of a mail
 * that tells a person their password.
 * <ul>
 *   <li>{@code keep} (default, and any other value): its text, unless the sender marked it
 *       {@code confidential}.</li>
 *   <li>{@code drop}: a note, whoever sent it. The mail itself, its copies, its charge and the
 *       sender's daily cap are the same with either value.</li>
 * </ul>
 */
@Slf4j
@Component
public class CredentialMailText {

    /** admin-core marks these mails to learners and guardians confidential. */
    private static final Set<String> LEARNER_LOGIN_MAILS =
            Set.of("LEARNER_CREDENTIALS_SHARED", "GUARDIAN_ACCOUNT_CREATED");

    /** A login whose template admin-core fills in itself, so no merge tag is left to see here. */
    private static final Set<String> FILLED_LOGIN_MAILS = Set.of("SUB_ORG_PARTNER_WELCOME");

    /**
     * Mails that arrive filled in and show a login only some of the time: those of the forms, those sent
     * from a learner's profile, and a stored mail sent again.
     */
    private static final Set<String> READ_FOR_A_LOGIN = Set.of("ADMISSION_FORM_SUBMISSION",
            "APPLICATION_FORM_SUBMISSION", "ENQUIRY_FORM_SUBMISSION", "STUDENT_SIDE_VIEW", "STUDENT_TIMELINE_RESEND");

    /** "Password: ...", "password is ...", or the word alone in its cell as in a table of login details. */
    private static final Pattern PASSWORD_LABEL = Pattern.compile(
            "\\bpassword\\b\\s*+(?:(?:&nbsp;|<[^>]*+>)\\s*+){0,12}+(?:[:=]|is\\b)|>\\s*+password\\s*+<",
            Pattern.CASE_INSENSITIVE);

    private final boolean drop;

    @Autowired
    public CredentialMailText(@Value("${credential-mails.text:keep}") String value) {
        this("drop".equals(value == null ? "" : value.trim().toLowerCase(Locale.ROOT)));
        log.info("credential-mails.text={}", drop ? "drop" : "keep");
    }

    private CredentialMailText(boolean drop) {
        this.drop = drop;
    }

    /** For a service built without the switch. */
    public static CredentialMailText keeping() {
        return new CredentialMailText(false);
    }

    public boolean drops() {
        return drop;
    }

    /**
     * Whether a mail marked confidential is handled like any other mail, with only its text left out of
     * the history. The others (a staff member's login) are never held for the next sending window.
     */
    public boolean onlyTheText(UnifiedSendRequest.SendOptions options) {
        return Boolean.TRUE.equals(options.getConfidentialTextOnly())
                || drop && LEARNER_LOGIN_MAILS.contains(kindOf(options.getSource()));
    }

    /**
     * What is kept of one mail.
     *
     * @param templateSubject subject before its merge tags were filled in, or null
     * @param templateBody    text before its merge tags were filled in, or null
     * @param variables       what the tags of this recipient are filled with
     */
    public KeptText of(UnifiedSendRequest.SendOptions options, String templateSubject, String templateBody,
            Map<String, String> variables, String subject, String body) {
        boolean marked = Boolean.TRUE.equals(options.getConfidential())
                || Boolean.TRUE.equals(options.getConfidentialTextOnly());
        if (!marked && !drop) {
            return KeptText.FULL;
        }
        if (PasswordTags.shownIn(subject, variables)) {
            return KeptText.NOTE_WITHOUT_SUBJECT;
        }
        return marked || PasswordTags.usedIn(templateSubject) || PasswordTags.usedIn(templateBody)
                || PasswordTags.shownIn(body, variables) || tellsALogin(kindOf(options.getSource()), body)
                ? KeptText.NOTE : KeptText.FULL;
    }

    private static boolean tellsALogin(String kind, String body) {
        return FILLED_LOGIN_MAILS.contains(kind)
                || READ_FOR_A_LOGIN.contains(kind) && PASSWORD_LABEL.matcher(body).find();
    }

    /** admin-core sends its events as "event:&lt;EVENT&gt;". */
    private static String kindOf(String source) {
        String kind = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        return kind.startsWith("EVENT:") ? kind.substring("EVENT:".length()) : kind;
    }
}
