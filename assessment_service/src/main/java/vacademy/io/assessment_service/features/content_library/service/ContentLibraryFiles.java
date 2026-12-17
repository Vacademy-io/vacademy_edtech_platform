package vacademy.io.assessment_service.features.content_library.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Moves a library file from its source site into media_service storage. The id is reserved
 * first (media hands out the id together with an upload link), the bytes follow later.
 */
@Component
public class ContentLibraryFiles {

    private static final String SOURCE = "CONTENT_LIBRARY";
    /** A single S3 PUT takes at most 5 GB. */
    private static final long MAX_BYTES = 5L * 1024 * 1024 * 1024;

    private final InternalClientUtils client;
    private final ObjectMapper mapper;
    private final String mediaBaseUrl;
    private final String clientName;
    private final Set<String> allowedHosts;

    public ContentLibraryFiles(InternalClientUtils client, ObjectMapper mapper,
                               @Value("${media.service.baseurl}") String mediaBaseUrl,
                               @Value("${spring.application.name:assessment_service}") String clientName,
                               @Value("${content.library.copy-hosts:obj.diksha.gov.in,files.odev.oci.diksha.gov.in,d1om4dxj9e7kkd.cloudfront.net}") String hosts) {
        this.client = client;
        this.mapper = mapper;
        this.mediaBaseUrl = mediaBaseUrl.trim();
        this.clientName = clientName;
        this.allowedHosts = Arrays.stream(hosts.split(",")).map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty()).collect(Collectors.toSet());
    }

    /** Only known sites over https, so an imported address can never point into our own network. */
    public boolean canCopyFrom(String url) {
        try {
            URI uri = uri(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getPort() == -1 && allowedHosts.contains(uri.getHost().toLowerCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return false;
        }
    }

    public String reserve(String kind) {
        String name = "PDF".equals(kind) ? "library.pdf" : "library.mp4";
        JsonNode out = call("POST", "/media-service/internal/get-signed-url?fileName=" + name + "&fileType="
                + contentType(kind) + "&source=" + SOURCE + "&sourceId=" + SOURCE);
        String id = out.path("id").asText("");
        if (id.isEmpty()) throw new VacademyException("File storage did not answer. Please try again");
        return id;
    }

    /** Streams the file across without holding it in memory. Returns its size. */
    public long copy(String fileId, String kind, String sourceUrl) throws IOException {
        if (!canCopyFrom(sourceUrl)) throw new IOException("This site is not on the list we copy from");
        HttpURLConnection in = open(uri(sourceUrl));
        in.setInstanceFollowRedirects(false);
        try {
            int status = in.getResponseCode();
            long size = in.getContentLengthLong();
            if (status != 200) throw new IOException("source answered " + status);
            if (size <= 0 || size > MAX_BYTES) throw new IOException("source gave an unusable size: " + size);
            String type = in.getContentType();
            if (type != null && type.toLowerCase(Locale.ROOT).startsWith("text/html")) {
                throw new IOException("source answered a web page, not a file");
            }
            String uploadUrl = call("POST", "/media-service/internal/get-upload-url/id?fileId=" + fileId)
                    .path("url").asText("");
            if (uploadUrl.isEmpty()) throw new IOException("no upload link");
            HttpURLConnection out = open(URI.create(uploadUrl));
            try {
                out.setRequestMethod("PUT");
                out.setDoOutput(true);
                out.setFixedLengthStreamingMode(size);
                out.setRequestProperty("Content-Type", contentType(kind));
                try (InputStream from = in.getInputStream(); OutputStream to = out.getOutputStream()) {
                    from.transferTo(to);
                }
                if (out.getResponseCode() / 100 != 2) throw new IOException("storage answered " + out.getResponseCode());
            } finally {
                out.disconnect();
            }
            return size;
        } finally {
            in.disconnect();
        }
    }

    private static HttpURLConnection open(URI uri) throws IOException {
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(120_000);
        return c;
    }

    private static URI uri(String url) {
        return URI.create(url.trim().replace(" ", "%20"));
    }

    private static String contentType(String kind) {
        return "PDF".equals(kind) ? "application/pdf" : "video/mp4";
    }

    private JsonNode call(String method, String route) {
        String body = client.makeHmacRequest(clientName, method, mediaBaseUrl, route, null).getBody();
        try {
            return mapper.readTree(body == null ? "{}" : body);
        } catch (IOException e) {
            throw new VacademyException("File storage gave an unreadable answer");
        }
    }
}
