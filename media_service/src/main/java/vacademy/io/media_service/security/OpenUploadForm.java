package vacademy.io.media_service.security;

import lombok.extern.slf4j.Slf4j;

import java.util.regex.Pattern;

/**
 * Ties an upload link from the open {@code POST /public/get-signed-url} route to the public form
 * it was issued for.
 *
 * <p>The form id the page sends ({@code form_id}: lead form audience id, live-class session id,
 * ...) becomes a {@code form-<id>} folder in the object key, under the usual
 * {@code <source>/<sourceId>/}. The signed upload link only writes that exact key, so the file's
 * link names the form it was issued for, and the service that takes the submission compares it
 * with the form being submitted (admin-core {@code OpenUploadFormCheck}).
 *
 * <p>An anonymous request with no usable form id is still served as before and logged once as
 * {@code OPEN_UPLOAD_FORM_WOULD_REFUSE route=public/get-signed-url reason=no_form_id|bad_form_id}.
 */
@Slf4j
public final class OpenUploadForm {

    public static final String FOLDER_PREFIX = "form-";
    static final String ROUTE = "public/get-signed-url";
    private static final Pattern FORM_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private OpenUploadForm() {
    }

    /**
     * The form id to record in the key, or {@code null} when none was sent or it is not a plain
     * id. Logs the anonymous requests that carry none.
     */
    public static String formIdToRecord(String raw, boolean trustedCaller) {
        String id = raw == null ? "" : raw.trim();
        if (!id.isEmpty() && FORM_ID.matcher(id).matches()) {
            return id;
        }
        if (!trustedCaller) {
            log.warn("OPEN_UPLOAD_FORM_WOULD_REFUSE route={} reason={}", ROUTE,
                    id.isEmpty() ? "no_form_id" : "bad_form_id");
        }
        return null;
    }

    /** The folder under {@code <source>/} for an upload: {@code <sourceId>/form-<id>}. */
    public static String folder(String sourceId, String formId) {
        return formId == null ? sourceId : sourceId + "/" + FOLDER_PREFIX + formId;
    }
}
