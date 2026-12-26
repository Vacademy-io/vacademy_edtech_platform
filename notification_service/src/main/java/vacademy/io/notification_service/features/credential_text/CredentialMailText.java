package vacademy.io.notification_service.features.credential_text;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code credential-mails.text} (env CREDENTIAL_MAILS_TEXT): what the message history keeps of a mail
 * that tells a person their password.
 * <ul>
 *   <li>{@code keep} (default, and any other value): its text, unless the sender marked it
 *       {@code confidential}.</li>
 *   <li>{@code drop}: a note, for every mail recognised as one; and of a mail that comes in, its text
 *       with "[not kept]" in place of the passwords it quotes. The mail itself, its copies, its charge
 *       and the sender's daily cap are the same with either value.</li>
 * </ul>
 */
@Slf4j
@Component
public class CredentialMailText {

    /**
     * The login of a learner or a guardian. Marked confidential, such a mail still goes out like any
     * other: it waits for the sender's next day and has the copies its caller asks for.
     */
    private static final Set<String> LEARNER_LOGIN_MAILS =
            Set.of("LEARNER_CREDENTIALS_SHARED", "GUARDIAN_ACCOUNT_CREATED");

    /** A login whose template admin-core fills in itself, so no merge tag is left to see here. */
    private static final Set<String> FILLED_LOGIN_MAILS = Set.of("SUB_ORG_PARTNER_WELCOME");

    /**
     * Mails that arrive filled in and show a login only some of the time: those of the forms, those sent
     * from a learner's profile, and a stored mail sent again. Those of an automation too: its step can
     * fill the text in itself, or feed a tag of any name from the data of its run.
     */
    private static final Set<String> READ_FOR_A_LOGIN = Set.of("ADMISSION_FORM_SUBMISSION",
            "APPLICATION_FORM_SUBMISSION", "ENQUIRY_FORM_SUBMISSION", "STUDENT_SIDE_VIEW", "STUDENT_TIMELINE_RESEND",
            "WORKFLOW");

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
        if (PasswordTags.usedIn(templateSubject) || PasswordTags.shownIn(subject, variables)) {
            return KeptText.NOTE_WITHOUT_SUBJECT;
        }
        String kind = kindOf(options.getSource());
        KeptText read = drop && READ_FOR_A_LOGIN.contains(kind) ? read(subject, body) : KeptText.FULL;
        if (read != KeptText.FULL) {
            return read;
        }
        if (marked || PasswordTags.usedIn(templateBody) || PasswordTags.shownIn(body, variables)
                || FILLED_LOGIN_MAILS.contains(kind)) {
            return KeptText.NOTE;
        }
        // Looked at with drop: a row it waits in says so, and the mail is not looked at again.
        return drop ? KeptText.FULL_DECIDED : KeptText.FULL;
    }

    /**
     * What is kept of a mail that has waited, for the sender's next day or for credits. The id of its row
     * says so when that was decided as it was queued, and it is not decided again. An id that says nothing
     * is the one of a mail nobody looked at: queued with {@code keep}, or by a caller that hands its mail
     * over as it is. With {@code drop} such a mail is decided by its words: a row does not hold who asked
     * for the mail, nor its template.
     */
    public KeptText ofWaiting(String rowId, String subject, String body) {
        KeptText kept = KeptText.ofRowId(rowId);
        return drop && kept == KeptText.FULL ? read(subject, body) : kept;
    }

    /**
     * A mail that came in, plain text or HTML, as the history shows it: with {@code drop}, "[not kept]" in
     * place of each password that stands after a label, as in a quoted mail. {@code text} itself when it
     * has none, and always with {@code keep}.
     */
    public String withoutPasswords(String text) {
        return drop ? PasswordLabel.withoutValues(text) : text;
    }

    /**
     * What the words of a mail say that is here with its values filled in: a note when a password stands
     * after a label. A label alone ("If your password is not working, write to us") tells nobody a
     * password.
     */
    static KeptText read(String subject, String body) {
        if (PasswordLabel.showsAValue(subject)) {
            return KeptText.NOTE_WITHOUT_SUBJECT;
        }
        return PasswordLabel.showsAValue(body) ? KeptText.NOTE : KeptText.FULL;
    }

    /** admin-core sends its events as "event:&lt;EVENT&gt;". */
    private static String kindOf(String source) {
        String kind = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        return kind.startsWith("EVENT:") ? kind.substring("EVENT:".length()) : kind;
    }
}
