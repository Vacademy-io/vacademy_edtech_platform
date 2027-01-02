package vacademy.io.common.core.exception;

import org.springframework.http.converter.HttpMessageConversionException;

import java.sql.SQLException;
import java.util.regex.Pattern;

/**
 * The error text a caller may see. Messages written for people pass through unchanged; text that
 * comes from the database driver, the ORM or the JVM (statements, table and class names) is
 * replaced with a plain sentence. The full exception still goes to the log.
 */
final class ClientErrorText {

    static final String GENERIC = "Something went wrong. Please try again.";
    /** Clients look for "already exists" to tell a repeat from a failure; keep those words. */
    static final String DUPLICATE = "This record already exists.";
    static final String UNREADABLE = "The request could not be read. Please check the values sent.";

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
    private static final Pattern DUPLICATE_KEY =
            Pattern.compile("duplicate key|violates unique constraint", Pattern.CASE_INSENSITIVE);

    private ClientErrorText() {
    }

    /** For exceptions whose message was chosen by our own code: only leaked internals are replaced. */
    static String of(String message) {
        if (message == null || !INTERNAL.matcher(message).find()) {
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
