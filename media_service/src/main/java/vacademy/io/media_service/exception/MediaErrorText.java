package vacademy.io.media_service.exception;

import org.springframework.http.converter.HttpMessageConversionException;

import java.sql.SQLException;
import java.util.regex.Pattern;

/**
 * The error text a caller of the file service may see. Messages written for people pass through
 * unchanged; text that comes from the database driver, the ORM, the JVM or the storage client
 * (statements, table and class names, file addresses) is replaced with a plain sentence. The full
 * exception still goes to the log.
 *
 * <p>This is the rule the other services follow ({@code ClientErrorText} in the shared library,
 * which is visible only inside its own package), plus what the storage client writes.
 */
final class MediaErrorText {

    static final String GENERIC = "Something went wrong. Please try again.";
    /** Clients look for "already exists" to tell a repeat from a failure; keep those words. */
    static final String DUPLICATE = "This record already exists.";
    static final String UNREADABLE = "The request could not be read. Please check the values sent.";

    /** The same list as the shared rule; keep the two in step. */
    private static final Pattern INTERNAL = Pattern.compile(
            "could not (execute (statement|batch|query)|prepare statement|extract ResultSet"
                    + "|initialize proxy|determine data type)"
                    + "|JDBC exception|PreparedStatement|\\bSQL \\[|\\bBatch entry \\d"
                    + "|violates [a-z -]*constraint|duplicate key value|\\brelation \""
                    + "|\\borg\\.(hibernate|postgresql|springframework)\\."
                    + "|\\bjava\\.(lang|util|sql|time)\\.|\\bvacademy\\.io\\.[a-z_]+\\."
                    + "|Cannot (invoke|read field|assign field) \""
                    // Server file paths and file-system errors ("... at: /app/docs/x.md").
                    + "|(^|[\\s:'\"(=])/(app|tmp|home|root|usr|var|opt|etc|srv|data|mnt|workspace)/\\S"
                    + "|\\bjava\\.(io|nio)\\.|No such file or directory|NoSuchFileException|FileNotFoundException",
            Pattern.CASE_INSENSITIVE);
    /** What the storage client writes: its class names, service and request ids, failure sentences, file addresses. */
    private static final Pattern STORAGE = Pattern.compile(
            "\\bcom\\.amazonaws\\.|\\(Service: |\\bRequest ID: |Unable to execute HTTP request"
                    + "|Unable to verify integrity of data"
                    + "|\\bs3://|\\.amazonaws\\.com\\b|[?&](X-Amz-|Key-Pair-Id=)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DUPLICATE_KEY =
            Pattern.compile("duplicate key|violates unique constraint", Pattern.CASE_INSENSITIVE);

    private MediaErrorText() {
    }

    /** For exceptions whose message was chosen by our own code: only text from underneath is replaced. */
    static String of(String message) {
        if (message == null || !(INTERNAL.matcher(message).find() || STORAGE.matcher(message).find())) {
            return message;
        }
        return DUPLICATE_KEY.matcher(message).find() ? DUPLICATE : GENERIC;
    }

    /** For exceptions nobody chose a message for. */
    static String ofUnexpected(Throwable ex) {
        if (ex instanceof HttpMessageConversionException) {
            return UNREADABLE;
        }
        Throwable cause = ex;
        for (int depth = 0; cause != null && depth < 12; depth++, cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                String text = String.valueOf(cause.getMessage());
                return DUPLICATE_KEY.matcher(text).find() ? DUPLICATE : GENERIC;
            }
        }
        return of(ex.getLocalizedMessage());
    }
}
