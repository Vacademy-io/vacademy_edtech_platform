package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.features.telephony.enums.ProviderType;
import vacademy.io.admin_core_service.features.telephony.spi.RecordingFetcher;
import vacademy.io.admin_core_service.features.telephony.spi.dto.ProviderCredentials;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Locale;

/**
 * Copies an MCUBE recording into our storage. MCUBE links are plain S3 URLs
 * ({@code s3.ap-south-1.amazonaws.com/app.mcube.com/recordings/…}). The URL arrives on
 * a webhook, so only https links on MCUBE's own hosts are fetched — never an arbitrary
 * address someone slipped into a payload.
 */
@Component
public class McubeRecordingFetcher implements RecordingFetcher {

    @Autowired private McubeHttpClient httpClient;

    @Override
    public String providerType() {
        return ProviderType.MCUBE;
    }

    @Override
    public InputStream fetch(String recordingUrl, ProviderCredentials creds) throws IOException {
        if (!isMcubeRecordingUrl(recordingUrl)) {
            throw new IOException("refusing non-MCUBE recording URL");
        }
        return httpClient.openRecording(recordingUrl);
    }

    static boolean isMcubeRecordingUrl(String url) {
        try {
            URI u = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            String path = u.getPath() == null ? "" : u.getPath();
            if (host.equals("mcube.com") || host.endsWith(".mcube.com")) return true;
            // Path-style S3: s3.<region>.amazonaws.com/app.mcube.com/...
            if (host.matches("s3([.-][a-z0-9-]+)?\\.amazonaws\\.com") && path.startsWith("/app.mcube.com/")) {
                return true;
            }
            // Virtual-hosted S3: app.mcube.com.s3.<region>.amazonaws.com
            return host.startsWith("app.mcube.com.s3") && host.endsWith(".amazonaws.com");
        } catch (Exception e) {
            return false;
        }
    }
}
