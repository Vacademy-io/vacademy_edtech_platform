package vacademy.io.media_service.security;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns a raw link to the private media bucket (or a bare object key) into the object key,
 * and reads the institute id a key carries.
 *
 * <p>Accepted link forms: {@code https://<bucket>.s3.amazonaws.com/<key>},
 * {@code https://<bucket>.s3.<region>.amazonaws.com/<key>},
 * {@code https://<bucket>.s3-<region>.amazonaws.com/<key>} and the path style
 * {@code https://s3[.<region>].amazonaws.com/<bucket>/<key>}. Query and fragment are dropped;
 * the path is percent-decoded ({@code +} stays a plus). Links to any other host are not
 * private-bucket links and yield {@code null}.
 */
public final class PrivateMediaKey {

    private static final Pattern UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private static final int MAX_KEY_LENGTH = 1024;

    /** Top-level folders whose second segment is the institute id. */
    private static final java.util.Set<String> INSTITUTE_IN_SECOND_SEGMENT = java.util.Set.of("SUPPORT_ATTACHMENT");

    private static final String LESSON_FOLDER = vacademy.io.media_service.service.LessonFileService.PREFIX;

    private PrivateMediaKey() {
    }

    /** True when the value is a link to this bucket (any of the accepted forms). */
    public static boolean isBucketLink(String value, String bucket) {
        return value != null && bucket != null && !bucket.isBlank() && keyFromLink(value.trim(), bucket) != null;
    }

    /**
     * The object key for a private-bucket link or a bare key; {@code null} for a link to
     * another host, or for a value that cannot be a key.
     */
    public static String keyOf(String value, String bucket) {
        if (value == null || bucket == null || bucket.isBlank()) {
            return null;
        }
        String v = value.trim();
        if (v.isEmpty()) {
            return null;
        }
        String key;
        if (v.regionMatches(true, 0, "http://", 0, 7) || v.regionMatches(true, 0, "https://", 0, 8)) {
            key = keyFromLink(v, bucket);
        } else if (v.contains("://")) {
            return null;
        } else {
            key = stripLeadingSlashes(cutQuery(v));
        }
        return valid(key) ? key : null;
    }

    /** The institute id the key carries, or {@code null}. */
    public static String instituteOf(String key) {
        if (key == null) {
            return null;
        }
        // A protected lesson file keeps its old key behind the folder name.
        String own = key.startsWith(LESSON_FOLDER) ? key.substring(LESSON_FOLDER.length()) : key;
        String[] parts = own.split("/", 3);
        if (parts.length >= 2 && UUID.matcher(parts[0]).matches()) {
            return parts[0].toLowerCase(Locale.ROOT);
        }
        if (parts.length >= 3 && INSTITUTE_IN_SECOND_SEGMENT.contains(parts[0]) && UUID.matcher(parts[1]).matches()) {
            return parts[1].toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private static String keyFromLink(String link, String bucket) {
        int schemeEnd = link.indexOf("://");
        if (schemeEnd < 0) {
            return null;
        }
        String rest = link.substring(schemeEnd + 3);
        int slash = rest.indexOf('/');
        String host = (slash < 0 ? rest : rest.substring(0, slash));
        int cut = indexOfAny(host, "?#");
        if (cut >= 0) {
            host = host.substring(0, cut);
        }
        int at = host.lastIndexOf('@');
        if (at >= 0) {
            return null; // user-info in a media link is never ours
        }
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        host = host.toLowerCase(Locale.ROOT);
        String path = slash < 0 ? "" : cutQuery(rest.substring(slash + 1));
        String b = bucket.toLowerCase(Locale.ROOT);

        String key;
        if (isVirtualHost(host, b)) {
            key = path;
        } else if (isPathStyleHost(host)) {
            String prefix = bucket + "/";
            if (!path.startsWith(prefix)) {
                return null;
            }
            key = path.substring(prefix.length());
        } else {
            return null;
        }
        try {
            key = URLDecoder.decode(key.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return stripLeadingSlashes(key);
    }

    private static boolean isVirtualHost(String host, String bucket) {
        if (!host.startsWith(bucket + ".s3") || !host.endsWith(".amazonaws.com")) {
            return false;
        }
        String middle = host.substring(bucket.length() + 3, host.length() - ".amazonaws.com".length());
        // "" (global), ".<region>", "-<region>", ".dualstack.<region>"
        return middle.isEmpty() || middle.matches("[.-][a-z0-9.-]+");
    }

    private static boolean isPathStyleHost(String host) {
        return host.equals("s3.amazonaws.com") || host.matches("s3[.-][a-z0-9-]+\\.amazonaws\\.com");
    }

    private static String cutQuery(String s) {
        int cut = indexOfAny(s, "?#");
        return cut >= 0 ? s.substring(0, cut) : s;
    }

    private static int indexOfAny(String s, String chars) {
        int best = -1;
        for (char c : chars.toCharArray()) {
            int i = s.indexOf(c);
            if (i >= 0 && (best < 0 || i < best)) {
                best = i;
            }
        }
        return best;
    }

    private static String stripLeadingSlashes(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == '/') {
            i++;
        }
        return s.substring(i);
    }

    private static boolean valid(String key) {
        if (key == null || key.isEmpty() || key.length() > MAX_KEY_LENGTH || key.endsWith("/")) {
            return false;
        }
        for (String part : key.split("/")) {
            if (part.equals("..") || part.equals(".")) {
                return false;
            }
        }
        for (int i = 0; i < key.length(); i++) {
            if (Character.isISOControl(key.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
