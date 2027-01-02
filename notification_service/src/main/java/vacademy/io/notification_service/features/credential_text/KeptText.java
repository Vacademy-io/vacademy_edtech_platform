package vacademy.io.notification_service.features.credential_text;

import vacademy.io.notification_service.service.EmailService;

import java.util.UUID;

/**
 * What the history keeps of one outgoing mail. A mail that waits, for the sender's next window or for
 * credits, needs its text until it goes out: its row carries the answer at the start of its id.
 */
public enum KeptText {

    /** The whole mail. Also the answer of a caller that has not looked at its mail: an id that says nothing. */
    FULL(""),
    /** The whole mail, for one that {@link CredentialMailText#of} looked at and found to tell nobody a password. */
    FULL_DECIDED("full-"),
    /** A note in place of the text. */
    NOTE("note-"),
    /** The note, and fixed words in place of a subject that shows the password. */
    NOTE_WITHOUT_SUBJECT("notes-");

    /** Stands in place of a subject that shows a password. */
    public static final String SUBJECT = "Login details";

    private final String idPrefix;

    KeptText(String idPrefix) {
        this.idPrefix = idPrefix;
    }

    public String text(String body) {
        return this == NOTE || this == NOTE_WITHOUT_SUBJECT ? EmailService.CONFIDENTIAL_NOTE : body;
    }

    public String subject(String subject) {
        return this == NOTE_WITHOUT_SUBJECT ? SUBJECT : subject;
    }

    /** The id of a new row for a mail that waits. */
    public String newRowId() {
        return idPrefix + UUID.randomUUID();
    }

    public static KeptText ofRowId(String id) {
        if (id == null) return FULL;
        if (id.startsWith(NOTE_WITHOUT_SUBJECT.idPrefix)) return NOTE_WITHOUT_SUBJECT;
        if (id.startsWith(NOTE.idPrefix)) return NOTE;
        return id.startsWith(FULL_DECIDED.idPrefix) ? FULL_DECIDED : FULL;
    }
}
