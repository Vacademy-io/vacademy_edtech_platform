package vacademy.io.admin_core_service.core.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.ServletRequestPathUtils;

/**
 * The path of a request in its decoded form, the form the handler mapping matches: each
 * {@code %xx} is read once and a {@code ;name=value} part of a segment is left out. A rule that
 * compares the path with routes of its own reads it here, so a path written with escapes gets
 * the answer of the plain one.
 */
public final class DecodedRequestPath {

    private DecodedRequestPath() {
    }

    /**
     * The path within the application as the handler mapping of this request read it; where no
     * mapping has read it yet (in a filter) it is read the same way. A separator that was sent
     * escaped stays {@code %2F}: it starts no new segment for the handler mapping, so it starts
     * none here. Null when the path cannot be decoded.
     */
    public static String of(HttpServletRequest request) {
        try {
            if (ServletRequestPathUtils.hasCachedPath(request)) {
                return text(ServletRequestPathUtils.getCachedPath(request));
            }
            try {
                return text(ServletRequestPathUtils.parseAndCache(request).pathWithinApplication());
            } finally {
                ServletRequestPathUtils.clearParsedRequestPath(request);
            }
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String text(Object path) {
        if (!(path instanceof PathContainer container)) {
            return path.toString();
        }
        StringBuilder decoded = new StringBuilder();
        for (PathContainer.Element element : container.elements()) {
            decoded.append(element instanceof PathContainer.PathSegment segment
                    ? segment.valueToMatch().replace("/", "%2F") : element.value());
        }
        return decoded.toString();
    }
}
