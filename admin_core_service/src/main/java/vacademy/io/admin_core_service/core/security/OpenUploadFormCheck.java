package vacademy.io.admin_core_service.core.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Files attached to a public form submission must have been uploaded through a link issued for
 * that same form.
 *
 * <p>Anonymous form pages upload through media-service {@code POST /public/get-signed-url}, which
 * stores a file under {@code CUSTOM_FIELD/PUBLIC_UPLOAD/form-<formId>/} when the page names its
 * form. The answer the page submits is that file's link, so the form folder in the link says
 * which form the upload link was issued for.
 *
 * <p>{@code security.open-upload-form.mode}: {@code log} writes
 * {@code OPEN_UPLOAD_FORM_WOULD_REFUSE route=... reason=... form=... files=...} and lets the
 * submission through; {@code enforce} (default) refuses a submission carrying a file uploaded for
 * another form. A file uploaded with no form named ({@code reason=no_form_id}: older pages, pages not
 * yet sending one) is only ever logged. Only ids and counts are logged.
 */
@Slf4j
@Component
public class OpenUploadFormCheck {

    static final String OTHER_FORM = "other_form";
    static final String NO_FORM_ID = "no_form_id";

    /** A public form upload in a link; group 1 is the form it was issued for, when recorded. */
    private static final Pattern PUBLIC_FORM_UPLOAD =
            Pattern.compile("/CUSTOM_FIELD/PUBLIC_UPLOAD/(?:form-([A-Za-z0-9_-]{1,64})/)?");
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final boolean enforce;

    @Autowired
    public OpenUploadFormCheck(@Value("${security.open-upload-form.mode:enforce}") String mode) {
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Checks the answers of one submission of form {@code formId}. Answers that hold no public
     * form upload are ignored. Throws 400 only when enforcing and a file was uploaded for
     * another form.
     */
    public void check(String route, String formId, Collection<String> answers) {
        if (formId == null || formId.isBlank() || answers == null || answers.isEmpty()) {
            return;
        }
        String form = formId.trim();
        int otherForm = 0;
        int noForm = 0;
        for (String answer : answers) {
            if (answer == null || answer.isEmpty()) {
                continue;
            }
            Matcher m = PUBLIC_FORM_UPLOAD.matcher(answer);
            while (m.find()) {
                String issuedFor = m.group(1);
                if (issuedFor == null) {
                    noForm++;
                } else if (!issuedFor.equalsIgnoreCase(form)) {
                    otherForm++;
                }
            }
        }
        if (otherForm > 0) {
            log.warn("OPEN_UPLOAD_FORM_WOULD_REFUSE route={} reason={} form={} files={}",
                    route, OTHER_FORM, safe(form), otherForm);
            if (enforce) {
                throw new VacademyException(HttpStatus.BAD_REQUEST,
                        "A file in this form was uploaded on a different form. Please upload it again.");
            }
        }
        if (noForm > 0) {
            log.warn("OPEN_UPLOAD_FORM_WOULD_REFUSE route={} reason={} form={} files={}",
                    route, NO_FORM_ID, safe(form), noForm);
        }
    }

    /**
     * The answers holding a public form upload issued for {@code formId}: the attachments of one
     * submission of that form. Answers with no such upload are left out.
     */
    public static List<String> uploadsIssuedFor(String formId, Collection<String> answers) {
        List<String> uploads = new ArrayList<>();
        if (formId == null || formId.isBlank() || answers == null) {
            return uploads;
        }
        String form = formId.trim();
        for (String answer : answers) {
            if (answer == null || answer.isEmpty()) {
                continue;
            }
            Matcher m = PUBLIC_FORM_UPLOAD.matcher(answer);
            while (m.find()) {
                if (form.equalsIgnoreCase(m.group(1))) {
                    uploads.add(answer);
                    break;
                }
            }
        }
        return uploads;
    }

    private static String safe(String id) {
        return SAFE_ID.matcher(id).matches() ? id : "other";
    }
}
